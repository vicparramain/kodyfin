"""kodyfin.transport against a scripted local server: requests as http.client sent them, answers by
length, chunked or up to the end, kept-alive connections, and the errors the clients retry on."""

import socket
import threading

import pytest

from kodyfin import jellyfin, transport


def read_request(stream):
    """(request line, {header: value}, body) of one request, or None at the connection's end."""
    line = stream.readline()
    if not line:
        return None
    headers = {}
    while True:
        header = stream.readline()
        if header in (b"\r\n", b""):
            break
        name, _, value = header.decode("latin-1").partition(":")
        headers[name.strip().lower()] = value.strip()
    body = stream.read(int(headers.get("content-length", "0")))
    return line.decode("latin-1").strip(), headers, body


class Server(object):
    """Answers each request with the next scripted answer (bytes); None closes the connection
    without answering. Notes every request and how many connections came."""

    def __init__(self, answers):
        self.listener = socket.socket()
        self.listener.bind(("127.0.0.1", 0))
        self.listener.listen(5)
        self.listener.settimeout(5)
        self.port = self.listener.getsockname()[1]
        self.answers, self.requests, self.connections = list(answers), [], 0
        self.thread = threading.Thread(target=self.serve, daemon=True)
        self.thread.start()

    def serve(self):
        try:
            while self.answers:
                connection, _ = self.listener.accept()
                self.connections += 1
                stream = connection.makefile("rb")
                while self.answers:
                    request = read_request(stream)
                    if request is None:
                        break
                    self.requests.append(request)
                    answer = self.answers.pop(0)
                    if answer is None:
                        break
                    connection.sendall(answer)
                    if b"onnection: close" in answer or answer.startswith(b"HTTP/1.0"):
                        break
                stream.close()
                connection.close()
        except OSError:
            pass
        finally:
            self.listener.close()


def connect(server):
    return transport.Connection("http", "127.0.0.1", server.port, timeout=5)


def test_a_request_goes_as_http_client_sent_it_and_its_answer_comes_by_length():
    server = Server([b"HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: 11\r\n\r\n{\"Items\":1}"])
    connection = connect(server)
    connection.request("GET", "/Items?ids=a%2Cb", headers={"Authorization": "MediaBrowser Token=\"t\"",
                                                            "Accept": "application/json"})
    response = connection.getresponse()
    assert (response.status, response.read(), response.will_close) == (200, b'{"Items":1}', False)
    assert response.getheader("Content-Type") == "application/json"
    line, headers, body = server.requests[0]
    assert line == "GET /Items?ids=a%2Cb HTTP/1.1"
    assert headers["host"] == "127.0.0.1:{}".format(server.port)
    assert headers["accept-encoding"] == "identity" and headers["authorization"] == 'MediaBrowser Token="t"'
    assert "content-length" not in headers and body == b""
    connection.close()


def test_a_post_carries_its_body_and_an_empty_one_says_so():
    server = Server([b"HTTP/1.1 204 No Content\r\n\r\n", b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"])
    connection = connect(server)
    connection.request("POST", "/UserPlayedItems/x", body=None, headers={})
    assert connection.getresponse().read() == b""  # 204: no body, the connection stays
    connection.request("POST", "/Sessions/Playing", body=b'{"a": 1}', headers={"Content-Type": "application/json"})
    assert connection.getresponse().read() == b"ok"
    assert server.requests[0][1]["content-length"] == "0"
    assert server.requests[1][1]["content-length"] == "8" and server.requests[1][2] == b'{"a": 1}'
    assert server.connections == 1  # kept alive between the two
    connection.close()


def test_a_chunked_answer_comes_whole_with_its_extensions_and_trailers():
    body = (b"HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n"
            b"5;name=value\r\nhello\r\n7\r\n, world\r\n0\r\nExpires: never\r\n\r\n")
    server = Server([body, b"HTTP/1.1 200 OK\r\nContent-Length: 4\r\n\r\nnext"])
    connection = connect(server)
    connection.request("GET", "/a")
    first = connection.getresponse()
    assert (first.read(), first.will_close) == (b"hello, world", False)
    connection.request("GET", "/b")  # the same connection reads on from where the chunks ended
    assert connection.getresponse().read() == b"next"
    assert server.connections == 1
    connection.close()


def test_connection_close_http_1_0_and_no_length_read_to_the_end():
    server = Server([b"HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 3\r\n\r\none",
                     b"HTTP/1.0 200 OK\r\nContent-Length: 3\r\n\r\ntwo",
                     b"HTTP/1.1 200 OK\r\nConnection: close\r\n\r\nthree, up to the end"])
    for expected in (b"one", b"two", b"three, up to the end"):
        connection = connect(server)
        connection.request("GET", "/")
        response = connection.getresponse()
        assert (response.read(), response.will_close) == (expected, True)
        connection.close()
    assert server.connections == 3


def test_a_continue_comes_before_the_answer():
    server = Server([b"HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"])
    connection = connect(server)
    connection.request("PUT", "/x", body=b"{}")
    assert connection.getresponse().read() == b"ok"
    connection.close()


def test_a_short_answer_or_a_closed_connection_is_an_oserror():
    server = Server([b"HTTP/1.1 200 OK\r\nContent-Length: 10\r\nConnection: close\r\n\r\nshort", None])
    connection = connect(server)
    connection.request("GET", "/")
    with pytest.raises(transport.ProtocolError):
        connection.getresponse()
    connection.close()
    connection = connect(server)
    connection.request("GET", "/")
    with pytest.raises(transport.RemoteDisconnected) as raised:
        connection.getresponse()
    assert isinstance(raised.value, OSError) and isinstance(raised.value, ConnectionResetError)
    connection.close()


def test_jellyfin_sends_again_on_a_new_connection_when_a_kept_one_was_dropped(monkeypatch):
    """The server lets a kept connection go between two requests: the second request goes once
    more on a new connection, as with http.client."""
    monkeypatch.setattr(jellyfin, "_IDLE", {})
    server = Server([b"HTTP/1.1 200 OK\r\nContent-Length: 13\r\n\r\n{\"Items\": []}", None,
                     b"HTTP/1.1 200 OK\r\nContent-Length: 13\r\n\r\n{\"Items\": []}"])
    api = jellyfin.Client("http://127.0.0.1:{}".format(server.port), "token", "user", "device", timeout=5)
    assert api.get("/Items") == {"Items": []}
    assert api.get("/Items") == {"Items": []}
    assert server.connections == 2 and len(server.requests) == 3
    for kept in jellyfin._IDLE.values():
        for connection in kept:
            connection.close()


def test_jellyfin_says_what_failed_with_the_status():
    server = Server([b"HTTP/1.1 401 Unauthorized\r\nContent-Length: 0\r\n\r\n"])
    api = jellyfin.Client("http://127.0.0.1:{}".format(server.port), "token", "user", "device", timeout=5)
    with pytest.raises(jellyfin.JellyfinError) as raised:
        api.get("/Users/Me")
    assert raised.value.status == 401


def test_every_https_connection_shares_one_context_verifying_as_http_client_does():
    import ssl
    shared = transport.context()
    assert transport.context() is shared
    assert shared.check_hostname and shared.verify_mode == ssl.CERT_REQUIRED


def test_ipv6_hosts_and_other_ports_name_themselves_in_host():
    assert transport.Connection("https", "jellyfin.example").host_header() == "jellyfin.example"
    assert transport.Connection("https", "jellyfin.example", 8920).host_header() == "jellyfin.example:8920"
    assert transport.Connection("http", "::1", 8096).host_header() == "[::1]:8096"
    assert transport.Connection("http", "jellyfin.example", 80).host_header() == "jellyfin.example"


def test_a_requests_own_wait_reaches_an_open_connection(monkeypatch):
    """jellyfin's per-request timeout (a subtitle the server extracts first) changes the wait of a
    connection already open, and the next one it opens."""
    server = Server([b"HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok"])
    connection = connect(server)
    jellyfin._set_timeout(connection, 33)
    assert connection.timeout == 33 and connection.sock is None
    connection.request("GET", "/")
    assert connection.sock.gettimeout() == 33 and connection.getresponse().read() == b"ok"
    jellyfin._set_timeout(connection, 5)
    assert connection.sock.gettimeout() == 5
    connection.close()
