// Vesper en el móvil (phone/PhoneServer.kt): the Mando, Escribir, En la tele and Enviar of the household's phone.
// Every request goes to the TV that served the page, with its cookie and the page's own header (X-Vesper).
'use strict';
(function () {
  const W = JSON.parse(document.getElementById('words').textContent);
  const $ = (id) => document.getElementById(id);
  const statusLine = $('status');
  let statusTimer = 0;

  function say(text, fine) {
    clearTimeout(statusTimer);
    statusLine.textContent = text || '';
    statusLine.classList.toggle('fine', !!fine);
    statusLine.classList.toggle('on', !!text);
    if (text) statusTimer = setTimeout(() => statusLine.classList.remove('on'), 3500);
  }

  function told(done) {
    if (done === 'asleep') say(W.asleep);
    else if (done === 'busy') say(W.busy);
    else if (done === 'missing') say(W.missing);
    return done === 'done';
  }

  async function api(path, body) {
    let answer;
    try {
      answer = await fetch(path, body === undefined ? { credentials: 'same-origin', cache: 'no-store' } : {
        method: 'POST', credentials: 'same-origin', cache: 'no-store',
        headers: { 'Content-Type': 'application/json', 'X-Vesper': '1' }, body: JSON.stringify(body),
      });
    } catch (e) {
      say(W.lost);
      throw e;
    }
    if (answer.status === 401) {
      say(W.unpaired);
      setTimeout(() => location.reload(), 2500);
      throw new Error('unpaired');
    }
    const value = await answer.json().catch(() => ({}));
    if (!answer.ok) {
      say(W.failed);
      throw new Error(String(answer.status));
    }
    return value;
  }

  // The places
  const tabs = Array.from(document.querySelectorAll('.tab'));
  const goes = Array.from(document.querySelectorAll('nav [data-go]'));
  let place = 'remote';
  function show(name) {
    place = name;
    tabs.forEach((tab) => { tab.hidden = tab.dataset.tab !== name; });
    goes.forEach((go) => go.classList.toggle('on', go.dataset.go === name));
    try { localStorage.setItem('vesper.place', name); } catch (e) { /* private mode */ }
    if (name === 'now') poll(); else stopPolling();
  }
  goes.forEach((go) => go.addEventListener('click', () => show(go.dataset.go)));

  // Mando: each key once, in order; the arrows repeat while held, as the remote's do
  let keys = Promise.resolve();
  function key(name) {
    if (navigator.vibrate) navigator.vibrate(8);
    keys = keys.then(() => api('/api/key', { key: name }).then((answer) => told(answer.done)).catch(() => {}));
  }
  document.querySelectorAll('[data-key]').forEach((button) => {
    const name = button.dataset.key;
    const repeats = ['up', 'down', 'left', 'right'].includes(name);
    let wait = 0;
    let again = 0;
    const stop = () => {
      clearTimeout(wait);
      clearInterval(again);
      button.classList.remove('held');
    };
    button.addEventListener('pointerdown', (event) => {
      event.preventDefault();
      button.classList.add('held');
      key(name);
      if (repeats) wait = setTimeout(() => { again = setInterval(() => key(name), 110); }, 380);
    });
    ['pointerup', 'pointercancel', 'pointerleave'].forEach((type) => button.addEventListener(type, stop));
    // A keyboard's or a screen reader's press
    button.addEventListener('click', (event) => { if (event.detail === 0) key(name); });
    button.addEventListener('contextmenu', (event) => event.preventDefault());
  });

  // Escribir: words go to Buscar; a YouTube link offers its video and its name
  const shared = $('shared');
  function card(kind, title, buttons) {
    shared.replaceChildren();
    if (kind) {
      const label = document.createElement('div');
      label.className = 'kind';
      label.textContent = kind;
      shared.append(label);
    }
    const name = document.createElement('div');
    name.className = kind ? 'name' : 'line';
    name.textContent = title;
    shared.append(name);
    buttons.forEach(([text, act, quiet]) => {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = quiet ? 'wide quietly' : 'wide';
      button.textContent = text;
      button.addEventListener('click', act);
      shared.append(button);
    });
    shared.hidden = false;
  }
  async function search(words) {
    const answer = await api('/api/search', { text: words });
    if (told(answer.done)) say(W.searching.replace('%s', words), true);
  }
  $('writeForm').addEventListener('submit', async (event) => {
    event.preventDefault();
    const text = $('text').value.trim();
    if (!text) return;
    shared.hidden = true;
    try {
      const answer = await api('/api/share', { text });
      if (answer.kind === 'video') {
        const title = answer.title || W.video;
        card(W.video, title, [
          [W.watch, async () => {
            const done = await api('/api/watch', { id: answer.id, title: answer.title || '' });
            if (told(done.done)) say(W.watching, true);
          }],
          ...(answer.title ? [[W.searchFor.replace('%s', answer.title), () => search(answer.title), true]] : []),
        ]);
      } else if (answer.kind === 'words') {
        await search(answer.words);
      } else {
        card('', W.nothing, []);
      }
    } catch (e) { /* said */ }
  });

  // En la tele: what plays in Vesper, asked every 2 s while the place shows, moved on between
  let polling = 0;
  let ticking = 0;
  let now = null;
  let nowAt = 0;
  const time = (ms) => {
    const s = Math.max(0, Math.floor(ms / 1000));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const ss = String(s % 60).padStart(2, '0');
    return h ? `${h}:${String(m).padStart(2, '0')}:${ss}` : `${m}:${ss}`;
  };
  function drawNow() {
    const playing = now && now.kind !== 'none';
    $('playing').hidden = !playing;
    $('nothing').hidden = !!playing;
    if (!playing) return;
    const at = now.playing ? Math.min(now.duration || Infinity, now.position + (Date.now() - nowAt)) : now.position;
    $('nowKind').textContent = ({ music: W.music, podcast: W.podcast, radio: W.radio })[now.kind] || W.videoKind;
    $('nowTitle').textContent = now.title;
    $('nowLine').textContent = now.line || '';
    $('nowBar').style.width = now.duration > 0 ? `${Math.min(100, (100 * at) / now.duration)}%` : '0';
    $('nowAt').textContent = now.duration > 0 ? time(at) : '';
    $('nowEnd').textContent = now.duration > 0 ? time(now.duration) : '';
    // Songs go back and on by songs, a video and an episode by 10 s; a station, live, by neither
    const songs = now.kind === 'music';
    $('nowBack').hidden = now.kind === 'radio';
    $('nowAhead').hidden = now.kind === 'radio';
    $('nowBack').setAttribute('aria-label', songs ? W.previous : W.back10);
    $('nowAhead').setAttribute('aria-label', songs ? W.next : W.ahead10);
  }
  async function ask() {
    try {
      now = await api('/api/now');
      nowAt = Date.now();
      drawNow();
    } catch (e) { /* said */ }
  }
  function poll() {
    stopPolling();
    ask();
    polling = setInterval(() => { if (!document.hidden) ask(); }, 2000);
    ticking = setInterval(drawNow, 1000);
  }
  function stopPolling() {
    clearInterval(polling);
    clearInterval(ticking);
  }
  async function control(what) {
    if (navigator.vibrate) navigator.vibrate(8);
    try {
      const answer = await api('/api/now', { do: what });
      told(answer.done);
      setTimeout(ask, 350);
    } catch (e) { /* said */ }
  }
  $('nowToggle').addEventListener('click', () => control('toggle'));
  $('nowBack').addEventListener('click', () => control(now && now.kind === 'music' ? 'previous' : 'back'));
  $('nowAhead').addEventListener('click', () => control(now && now.kind === 'music' ? 'next' : 'ahead'));

  // Enviar: photos shown on the TV (made smaller on the phone first), a game into Juegos
  const progress = $('progress');
  const sendNote = $('sendNote');
  function upload(path, blob, type) {
    return new Promise((resolve) => {
      const request = new XMLHttpRequest();
      request.open('POST', path);
      request.setRequestHeader('X-Vesper', '1');
      request.setRequestHeader('Content-Type', type);
      request.upload.onprogress = (event) => {
        if (event.lengthComputable) $('progressBar').style.width = `${(100 * event.loaded) / event.total}%`;
      };
      request.onload = () => {
        let value = {};
        try { value = JSON.parse(request.responseText); } catch (e) { /* none */ }
        resolve({ status: request.status, value });
      };
      request.onerror = () => resolve({ status: 0, value: {} });
      request.send(blob);
    });
  }
  async function smaller(file) {
    try {
      const picture = await createImageBitmap(file);
      const scale = Math.min(1, 2560 / Math.max(picture.width, picture.height));
      const canvas = document.createElement('canvas');
      canvas.width = Math.round(picture.width * scale);
      canvas.height = Math.round(picture.height * scale);
      canvas.getContext('2d').drawImage(picture, 0, 0, canvas.width, canvas.height);
      const blob = await new Promise((done) => canvas.toBlob(done, 'image/jpeg', 0.9));
      return blob ? [blob, 'image/jpeg'] : [file, file.type || 'image/jpeg'];
    } catch (e) {
      return [file, file.type || 'image/jpeg'];
    }
  }
  function failed(status, value) {
    if (status === 0) return W.lost;
    if (status === 401) return W.unpaired;
    return ({ access: W.access, unknown: W.unknown, room: W.room, 'too long': W.tooLong })[value.error] || W.failed;
  }
  $('photoFiles').addEventListener('change', async (event) => {
    const files = Array.from(event.target.files || []);
    event.target.value = '';
    for (let i = 0; i < files.length; i++) {
      progress.hidden = false;
      $('progressBar').style.width = '0';
      sendNote.textContent = W.sending.replace('%d', `${i + 1}`).replace('%n', `${files.length}`);
      const [blob, type] = await smaller(files[i]);
      const { status, value } = await upload('/api/photo', blob, type);
      if (status !== 200) { sendNote.textContent = failed(status, value); break; }
      if (!told(value.done)) { sendNote.textContent = ''; break; }
      sendNote.textContent = W.sentPhoto;
    }
    progress.hidden = true;
  });
  $('gameFile').addEventListener('change', async (event) => {
    const file = (event.target.files || [])[0];
    event.target.value = '';
    if (!file) return;
    progress.hidden = false;
    $('progressBar').style.width = '0';
    sendNote.textContent = W.sendingGame.replace('%s', file.name);
    const { status, value } = await upload(`/api/game?name=${encodeURIComponent(file.name)}`, file, 'application/octet-stream');
    sendNote.textContent = status === 200 ? W.sentGame.replace('%s', value.name || file.name) : failed(status, value);
    progress.hidden = true;
  });

  let first = 'remote';
  try { first = localStorage.getItem('vesper.place') || 'remote'; } catch (e) { /* private mode */ }
  show(goes.some((go) => go.dataset.go === first) ? first : 'remote');
  document.addEventListener('visibilitychange', () => { if (!document.hidden && place === 'now') ask(); });
})();
