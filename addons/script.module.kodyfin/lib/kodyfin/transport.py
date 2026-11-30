"""HTTP/1.1 over kept-alive connections: the little the Jellyfin and TMDb clients need.

Not http.client: it brings the email package along (some fifteen modules, their regular
expressions compiled again in every interpreter), which takes as long to import as socket and ssl
together, and Kodi starts a new interpreter for every plugin call (measured on the PC: 25 ms of a
row's 110 ms of imports and setup). The requests and answers are the same: the request line,
Host, Accept-Encoding: identity, the caller's headers and a Content-Length; the answer by its
Content-Length, chunked, or up to the connection's end.

One TLS context serves every connection of the interpreter, verifying as http.client's default
does (the system's trusted certificates and the host name; HTTP/1.1 offered by ALPN): making one
reads every certificate the system trusts (28 ms on the PC), and a row may open several
connections at once.
"""

import socket
import threading

MAX_LINE = 65536
MAX_HEADERS = 100
NO_BODY = (204, 304)

_CONTEXT = []
_LOCK = threading.Lock()


class ProtocolError(OSError):
    """The answer is not HTTP as this reads it, or it ended early. An OSError, as a closed
    connection's errors are, so the clients handle both alike."""


class RemoteDisconnected(ProtocolError, ConnectionResetError):
    """The server closed the connection before answering: a kept one it let go of meanwhile."""


def context():
    """The TLS context this interpreter's HTTPS connections share."""
    with _LOCK:
        if not _CONTEXT:
            import ssl
            made = ssl.create_default_context()
            made.set_alpn_protocols(["http/1.1"])
            if made.post_handshake_auth is not None:
                made.post_handshake_auth = True
            _CONTEXT.append(made)
        return _CONTEXT[0]


class Response(object):
    """An answer, its body read whole: status, will_close (the connection cannot serve another
    request), read() and getheader()."""

    def __init__(self, status, reason, headers, body, will_close):
        self.status, self.reason, self.headers = status, reason, headers
        self.will_close = will_close
        self._body = body

    def read(self):
        return self._body

    def getheader(self, name, default=None):
        return self.headers.get(name.lower(), default)


class Connection(object):
    """One connection to scheme://host:port, opened at the first request and kept alive while the
    server allows it; one request at a time (request(), then getresponse())."""

    def __init__(self, scheme, host, port=None, timeout=20):
        self.scheme = scheme
        self.host = host
        self.port = port or (443 if scheme == "https" else 80)
        self.timeout = timeout
        self._sock = None
        self._file = None
        self._method = None

    @property
    def sock(self):
        """The open socket, or None, as http.client's: its wait may change while it is open."""
        return self._sock

    def connect(self):
        sock = socket.create_connection((self.host, self.port), self.timeout)
        try:
            sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)  # the request goes in one write
            if self.scheme == "https":
                sock = context().wrap_socket(sock, server_hostname=self.host)
        except BaseException:
            sock.close()
            raise
        self._sock, self._file = sock, sock.makefile("rb")

    def close(self):
        sock, stream, self._sock, self._file = self._sock, self._file, None, None
        for part in (stream, sock):
            if part is not None:
                try:
                    part.close()
                except OSError:
                    pass

    def host_header(self):
        host = "[{}]".format(self.host) if ":" in self.host else self.host
        default = 443 if self.scheme == "https" else 80
        return host if self.port == default else "{}:{}".format(host, self.port)

    def request(self, method, target, body=None, headers=None):
        if self._sock is None:
            self.connect()
        lines = ["{} {} HTTP/1.1".format(method, target), "Host: " + self.host_header(),
                 "Accept-Encoding: identity"]
        lines.extend("{}: {}".format(name, value) for name, value in (headers or {}).items())
        if body is not None:
            lines.append("Content-Length: {}".format(len(body)))
        elif method in ("POST", "PUT", "PATCH"):
            lines.append("Content-Length: 0")
        data = ("\r\n".join(lines) + "\r\n\r\n").encode("latin-1")
        self._sock.sendall(data + body if body else data)
        self._method = method

    def getresponse(self):
        stream = self._file
        if stream is None:
            raise ProtocolError("no request sent")
        while True:
            version, status, reason = self._status_line(stream)
            headers = self._headers(stream)
            if status != 100:  # a 100 Continue comes before the real answer
                break
        connection = headers.get("connection", "").lower()
        will_close = "close" in connection or (version == "HTTP/1.0" and "keep-alive" not in connection)
        if self._method == "HEAD" or status in NO_BODY or 100 <= status < 200:
            body = b""
        elif "chunked" in headers.get("transfer-encoding", "").lower():
            body = self._chunked(stream)
        else:
            length = self._length(headers.get("content-length"))
            if length is None:  # the body runs to the connection's end
                body, will_close = stream.read(), True
            else:
                body = stream.read(length)
                if len(body) < length:
                    raise ProtocolError("the answer ended {} bytes short".format(length - len(body)))
        if will_close:
            self.close()
        return Response(status, reason, headers, body, will_close)

    @staticmethod
    def _status_line(stream):
        line = stream.readline(MAX_LINE + 1)
        if not line:
            raise RemoteDisconnected("the server closed the connection without answering")
        if len(line) > MAX_LINE:
            raise ProtocolError("status line too long")
        parts = line.decode("iso-8859-1").strip().split(None, 2)
        try:
            version, status = parts[0], int(parts[1])
        except (IndexError, ValueError):
            raise ProtocolError("not an HTTP answer: {!r}".format(line[:40]))
        if not version.startswith("HTTP/") or not 100 <= status <= 999:
            raise ProtocolError("not an HTTP answer: {!r}".format(line[:40]))
        return version, status, parts[2] if len(parts) > 2 else ""

    @staticmethod
    def _headers(stream):
        headers, last = {}, None
        for _ in range(MAX_HEADERS + 1):
            line = stream.readline(MAX_LINE + 1)
            if len(line) > MAX_LINE:
                raise ProtocolError("header line too long")
            if line in (b"\r\n", b"\n", b""):
                return headers
            text = line.decode("iso-8859-1").rstrip("\r\n")
            if text[:1] in (" ", "\t") and last:  # a header folded over two lines
                headers[last] += " " + text.strip()
                continue
            name, _, value = text.partition(":")
            last = name.strip().lower()
            headers[last] = headers[last] + ", " + value.strip() if last in headers else value.strip()
        raise ProtocolError("more than {} headers".format(MAX_HEADERS))

    @staticmethod
    def _length(value):
        try:
            length = int(value)
        except (TypeError, ValueError):
            return None
        return length if length >= 0 else None

    @staticmethod
    def _chunked(stream):
        parts = []
        while True:
            line = stream.readline(MAX_LINE + 1)
            if not line:
                raise ProtocolError("the answer ended inside a chunk")
            try:
                size = int(line.split(b";", 1)[0].strip(), 16)
            except ValueError:
                raise ProtocolError("bad chunk size {!r}".format(line[:20]))
            if size == 0:
                break
            chunk = stream.read(size)
            if len(chunk) < size:
                raise ProtocolError("the answer ended inside a chunk")
            parts.append(chunk)
            stream.readline(MAX_LINE + 1)  # the chunk's closing CRLF
        while True:  # trailers, if any, up to the blank line
            line = stream.readline(MAX_LINE + 1)
            if line in (b"\r\n", b"\n", b""):
                return b"".join(parts)
