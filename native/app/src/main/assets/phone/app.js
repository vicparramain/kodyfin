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

  // Vesper updated on the TV since this page came (each answer names the TV's build): the new page at once, which then
  // says so, rather than this one speaking its old ways to the new TV (a game sent the old way was turned down)
  function stale(build) {
    if (!build || !W.build || build === W.build) return false;
    try { sessionStorage.setItem('vesper.updated', '1'); } catch (e) { /* private mode */ }
    location.reload();
    return true;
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
    if (stale(answer.headers.get('X-Vesper-Build'))) throw new Error('updated');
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

  // Enviar: photos shown on the TV (made smaller on the phone first), games into Juegos
  const progress = $('progress');
  const sendNote = $('sendNote');
  // [sent]: called once the whole file is on its way and the TV still works on it (an archive it opens)
  function upload(path, blob, type, sent) {
    return new Promise((resolve) => {
      const request = new XMLHttpRequest();
      request.open('POST', path);
      request.setRequestHeader('X-Vesper', '1');
      request.setRequestHeader('Content-Type', type);
      request.upload.onprogress = (event) => {
        if (event.lengthComputable) $('progressBar').style.width = `${(100 * event.loaded) / event.total}%`;
      };
      if (sent) request.upload.onload = sent;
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
  const REFUSALS = {
    access: 'access', unknown: 'unknown', room: 'room', 'too long': 'tooLong', system: 'wrongConsole', broken: 'broken',
    memory: 'memory', empty: 'empty', nothing: 'nothingInside',
  };
  function refusal(error) {
    return W[REFUSALS[error]] || W.failed;
  }
  // An archive the TV opens once it came whole (a PS1 game's .7z: a couple of minutes), asked about every 2 s; the
  // phone asleep or the TV away a moment are waited out, three minutes at most (on 12 December 2026 the phone's browser
  // dropped a connection held open while the TV opened the game, and said the TV was gone)
  async function opened(id) {
    let misses = 0;
    for (;;) {
      await new Promise((done) => setTimeout(done, 2000));
      try {
        const answer = await fetch('/api/game/opening', {
          method: 'POST', credentials: 'same-origin', cache: 'no-store',
          headers: { 'Content-Type': 'application/json', 'X-Vesper': '1' }, body: JSON.stringify({ id }),
        });
        if (answer.status === 401) return { status: 401, value: {} };
        const value = await answer.json();
        misses = 0;
        if (!value.opening) return { status: answer.status, value };
      } catch (e) {
        if (++misses >= 90) return { status: 0, value: {} };
      }
    }
  }
  function failed(status, value) {
    if (status === 0) return W.lost;
    if (status === 401) return W.unpaired;
    return refusal(value.error);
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
  // Games: the TV says first whether it takes each file and where (a file that does not say its console, a .cue, a .chd,
  // a .zip or .7z: the household chooses, once for the files after it that the same console takes); an archive is
  // opened on the TV once sent
  const systems = $('systems');
  function chooseConsole(file, options) {
    return new Promise((resolve) => {
      systems.replaceChildren();
      const label = document.createElement('div');
      label.className = 'kind';
      label.textContent = W.whichConsole;
      const name = document.createElement('div');
      name.className = 'name';
      name.textContent = file.name;
      const grid = document.createElement('div');
      grid.className = 'choices';
      const close = (key) => {
        systems.hidden = true;
        systems.replaceChildren();
        resolve(key);
      };
      options.forEach((option) => {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'wide quietly';
        button.textContent = option.name;
        button.addEventListener('click', () => close(option.key));
        grid.append(button);
      });
      const cancel = document.createElement('button');
      cancel.type = 'button';
      cancel.className = 'wide quietly';
      cancel.textContent = W.cancel;
      cancel.addEventListener('click', () => close(null));
      systems.append(label, name, grid, cancel);
      systems.hidden = false;
      systems.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    });
  }
  $('gameFile').addEventListener('change', async (event) => {
    const files = Array.from(event.target.files || []);
    event.target.value = '';
    let chosen = null;
    let kept = 0;
    let last = '';
    for (let i = 0; i < files.length; i++) {
      const file = files[i];
      let system = '';
      let answer;
      try {
        answer = await api('/api/game/check', { name: file.name, size: file.size });
        if (answer.ask) {
          const keys = answer.ask.map((option) => option.key);
          system = chosen && keys.includes(chosen) ? chosen : await chooseConsole(file, answer.ask);
          if (!system) {
            sendNote.textContent = '';
            break;
          }
          chosen = system;
          answer = await api('/api/game/check', { name: file.name, size: file.size, system });
        }
      } catch (e) {
        break; // said
      }
      if (answer.error) {
        sendNote.textContent = `${file.name}: ${refusal(answer.error)}`;
        break;
      }
      progress.hidden = false;
      $('progressBar').style.width = '0';
      sendNote.textContent = files.length > 1
        ? W.sendingOf.replace('%d', `${i + 1}`).replace('%n', `${files.length}`).replace('%s', file.name)
        : W.sendingGame.replace('%s', file.name);
      const path = `/api/game?name=${encodeURIComponent(file.name)}${system ? `&system=${encodeURIComponent(system)}` : ''}`;
      let { status, value } = await upload(path, file, 'application/octet-stream',
        answer.unpack ? () => { sendNote.textContent = W.unpacking; } : null);
      progress.hidden = true;
      if (status === 202 && value.opening) {
        sendNote.textContent = W.unpacking;
        ({ status, value } = await opened(value.opening));
      }
      if (status !== 200 || value.error) {
        sendNote.textContent = `${file.name}: ${failed(status, value)}`;
        break;
      }
      kept++;
      last = value.name || file.name;
    }
    progress.hidden = true;
    if (kept === files.length && kept > 1) sendNote.textContent = W.sentGames.replace('%d', `${kept}`);
    else if (kept === files.length && kept === 1) sendNote.textContent = W.sentGame.replace('%s', last);
  });

  let first = 'remote';
  try { first = localStorage.getItem('vesper.place') || 'remote'; } catch (e) { /* private mode */ }
  show(goes.some((go) => go.dataset.go === first) ? first : 'remote');
  try {
    if (sessionStorage.getItem('vesper.updated')) {
      sessionStorage.removeItem('vesper.updated');
      say(W.updated, true);
    }
  } catch (e) { /* private mode */ }
  // Back on the page from another app or tab: a quiet look at the TV's build, so a page from before an update goes
  async function stillFresh() {
    try {
      const answer = await fetch('/api/now', { credentials: 'same-origin', cache: 'no-store' });
      stale(answer.headers.get('X-Vesper-Build'));
    } catch (e) { /* the TV away: said when the household acts */ }
  }
  document.addEventListener('visibilitychange', () => {
    if (document.hidden) return;
    stillFresh();
    if (place === 'now') ask();
  });
  window.addEventListener('pageshow', (event) => { if (event.persisted) stillFresh(); });
})();
