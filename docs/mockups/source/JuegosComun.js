/*
 * Shared by the game boards (Juegos, Juego, JuegoPausa, JuegoApp, Mando, AjustesJuegos): the invented
 * catalogue, the pixel-art scenes that stand in for screenshots and boxes, the icons and the rail.
 * Every title, studio and picture here is invented; nothing is a real game or its artwork.
 */
(function () {
  'use strict';

  // ---------------------------------------------------------------- pixel art
  // Scenes are drawn on a tiny canvas and shown scaled with image-rendering: pixelated, as a
  // console's frame would be. Each scene draws in fractions of its size, so one scene serves a
  // 16:9 backdrop, a 4:3 frame and a box of any shape.
  function rng(seed) {
    let a = seed >>> 0;
    return function () {
      a = (a + 0x6D2B79F5) | 0;
      let t = Math.imul(a ^ (a >>> 15), 1 | a);
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
  }

  function Painter(w, h) {
    this.c = document.createElement('canvas');
    this.c.width = w;
    this.c.height = h;
    this.g = this.c.getContext('2d');
    this.w = w;
    this.h = h;
  }
  Painter.prototype = {
    rect(x, y, w, h, col) {
      this.g.fillStyle = col;
      this.g.fillRect(Math.round(x), Math.round(y), Math.max(1, Math.round(w)), Math.max(1, Math.round(h)));
    },
    px(x, y, col) {
      this.g.fillStyle = col;
      this.g.fillRect(Math.round(x), Math.round(y), 1, 1);
    },
    // A vertical gradient in solid bands, as an old console drew one, with a dithered seam
    // between two bands (a checkerboard all over reads as noise once the frame is scaled up)
    sky(y0, y1, cols) {
      const top = Math.round(y0), bottom = Math.round(y1);
      const n = cols.length, span = Math.max(1, bottom - top);
      for (let y = top; y < bottom; y++) {
        const t = (y - top) / span * n;
        const i = Math.min(n - 1, Math.floor(t));
        const f = t - i;
        const seam = i < n - 1 && f > 1 - 1.5 / (span / n);
        for (let x = 0; x < this.w; x++) this.px(x, y, seam && (x + y) % 2 === 0 ? cols[i + 1] : cols[i]);
      }
    },
    // A silhouette: for each column, fill from fn(x) down to the bottom
    ridge(fn, col, bottom) {
      const b = bottom === undefined ? this.h : bottom;
      for (let x = 0; x < this.w; x++) {
        const y = Math.round(fn(x));
        if (y < b) this.rect(x, y, 1, b - y, col);
      }
    },
    disc(cx, cy, r, col) {
      for (let y = Math.floor(cy - r); y <= Math.ceil(cy + r); y++) {
        for (let x = Math.floor(cx - r); x <= Math.ceil(cx + r); x++) {
          if ((x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r) this.px(x, y, col);
        }
      }
    },
    sprite(rows, x, y, pal, scale) {
      const s = scale || 1;
      rows.forEach((row, j) => {
        for (let i = 0; i < row.length; i++) {
          const col = pal[row[i]];
          if (col) this.rect(x + i * s, y + j * s, s, s, col);
        }
      });
    },
    // A 3x5 pixel font for the arcade's score line
    text(str, x, y, col) {
      const F = {
        '0': ['111', '101', '101', '101', '111'], '1': ['010', '110', '010', '010', '111'],
        '2': ['111', '001', '111', '100', '111'], '3': ['111', '001', '011', '001', '111'],
        '4': ['101', '101', '111', '001', '001'], '5': ['111', '100', '111', '001', '111'],
        '6': ['111', '100', '111', '101', '111'], '7': ['111', '001', '010', '010', '010'],
        '8': ['111', '101', '111', '101', '111'], '9': ['111', '101', '111', '001', '111'],
        'P': ['110', '101', '110', '100', '100'], 'H': ['101', '101', '111', '101', '101'],
        'I': ['111', '010', '010', '010', '111'], ' ': ['000', '000', '000', '000', '000']
      };
      let cx = x;
      for (const ch of str) {
        const glyph = F[ch] || F[' '];
        glyph.forEach((row, j) => { for (let i = 0; i < 3; i++) if (row[i] === '1') this.px(cx + i, y + j, col); });
        cx += 4;
      }
    },
    url() { return this.c.toDataURL('image/png'); }
  };

  // The sprites, a few pixels each
  const HERO = ['..aa..', '.aaaa.', '..bb..', '.cccc.', 'c.cc.c', '..dd..', '.d..d.'];
  const WITCH = ['....aa....', '...aaaa...', '..aaaaaa..', '....bb....', '...cccc...', 'eeeccccddd', '....cc....'];
  const SHIP = ['...a...', '..aaa..', '..aba..', '.aaaaa.', 'aa.a.aa', 'c..c..c'];
  const DRONE = ['.a.a.', 'aaaaa', 'a.b.a', '.aaa.'];
  const CAR = ['..aaaaaa..', '.abbbbbba.', 'aaaaaaaaaa', 'acaaaaaaca', 'dd......dd'];
  const KEY = ['.aaa.....', 'a...a....', 'a...aaaaa', 'a...a.a.a', '.aaa.....'];
  const PALM = ['.a.a.a.', 'aaaaaaa', '.a.b.a.', '...b...', '...b...', '...b...', '..bbb..'];

  const SCENES = {
    // Isla Bruma: a misty island at dawn, the explorer on the shore
    isla(p, r) {
      const w = p.w, h = p.h, hz = h * 0.56;
      p.sky(0, hz, ['#2b3d58', '#4e6a82', '#8eaab6', '#d9cbb3', '#f2dbb5']);
      p.disc(w * 0.7, hz - h * 0.12, h * 0.075, '#fff2d2');
      p.ridge((x) => hz - Math.max(0, Math.sin((x / w - 0.42) * Math.PI / 0.5) * h * 0.16), '#45606c', hz + 1);
      p.ridge((x) => hz - Math.max(0, Math.sin((x / w - 0.62) * Math.PI / 0.3) * h * 0.09), '#334c58', hz + 1);
      p.sprite(PALM, Math.round(w * 0.56), Math.round(hz - h * 0.19), { a: '#2c4a3c', b: '#3a3026' });
      p.sky(hz, h, ['#5c7f8d', '#3e6070', '#28465a', '#16303d']);
      for (let i = 0; i < w * 0.25; i++) p.rect(w * 0.66 + (r() - 0.5) * w * 0.08, hz + 2 + r() * h * 0.3, 2 + r() * 3, 1, '#f6dfb4');
      p.g.globalAlpha = 0.22;
      p.rect(0, hz - h * 0.05, w, h * 0.03, '#ffffff');
      p.rect(0, hz + h * 0.08, w * 0.7, h * 0.025, '#ffffff');
      p.g.globalAlpha = 1;
      p.ridge((x) => h * 0.86 - Math.max(0, (w * 0.45 - x)) * 0.25, '#c9b48b', h);
      p.ridge((x) => h * 0.93 - Math.max(0, (w * 0.4 - x)) * 0.25, '#93805b', h);
      p.sprite(HERO, Math.round(w * 0.22), Math.round(h * 0.86 - 13), { a: '#5b3a2a', b: '#f0c9a0', c: '#2f7d6b', d: '#2a2f3a' });
    },
    // Brujas del Páramo: the moon over the marsh, a witch crossing it
    paramo(p, r) {
      const w = p.w, h = p.h, hz = h * 0.66;
      p.sky(0, hz, ['#0a0f25', '#141b3f', '#28305e', '#4b3f70']);
      for (let i = 0; i < w * h / 70; i++) p.px(r() * w, r() * hz * 0.9, r() > 0.7 ? '#fff6d8' : '#a9b0e8');
      p.disc(w * 0.64, h * 0.3, h * 0.13, '#f2e7c4');
      p.disc(w * 0.61, h * 0.27, h * 0.025, '#d8cb9e');
      p.disc(w * 0.68, h * 0.34, h * 0.018, '#d8cb9e');
      p.sprite(WITCH, Math.round(w * 0.58), Math.round(h * 0.27), { a: '#1a1630', b: '#e7b98f', c: '#2d2450', d: '#8a5a2b', e: '#6b4a24' });
      p.rect(w * 0.8, hz - h * 0.2, w * 0.04, h * 0.2, '#0b0e1d');
      p.rect(w * 0.86, hz - h * 0.27, w * 0.05, h * 0.27, '#0b0e1d');
      p.rect(w * 0.92, hz - h * 0.16, w * 0.06, h * 0.16, '#0b0e1d');
      p.px(w * 0.88, hz - h * 0.2, '#ffcf6a');
      p.ridge((x) => hz - Math.abs(Math.sin(x * 0.21)) * h * 0.03, '#1a2338', hz + h * 0.06);
      p.sky(hz + h * 0.06, h, ['#121a2c', '#1c2a40', '#0e1524']);
      for (let i = 0; i < w * 0.6; i++) p.rect(r() * w, hz + h * 0.04 - r() * h * 0.08, 1, h * 0.06 + r() * h * 0.04, '#24304a');
      for (let i = 0; i < w * 0.12; i++) p.rect(w * 0.6 + (r() - 0.5) * w * 0.12, hz + h * 0.1 + r() * h * 0.2, 2, 1, '#c9bf98');
    },
    // Faro de Estaño: a tin lighthouse at sunset, platforms and coins
    faro(p, r) {
      const w = p.w, h = p.h, hz = h * 0.6;
      p.sky(0, hz, ['#35285c', '#7c3d7a', '#e05f7a', '#ff9e6c', '#ffd47c']);
      p.sky(hz, h, ['#2f4e7a', '#22395e', '#182a47']);
      for (let i = 0; i < w * 0.3; i++) p.rect(r() * w, hz + 1 + r() * (h - hz), 2 + r() * 4, 1, '#3f6696');
      const tx = w * 0.74, tw = Math.max(3, w * 0.055);
      for (let y = Math.round(h * 0.22); y < h * 0.62; y++) p.rect(tx, y, tw, 1, Math.floor(y / (h * 0.06)) % 2 ? '#c9553e' : '#e9e2d0');
      p.rect(tx - 1, h * 0.17, tw + 2, h * 0.05, '#2b2a3a');
      p.rect(tx, h * 0.18, tw, h * 0.03, '#fff3ae');
      p.g.globalAlpha = 0.28;
      p.g.fillStyle = '#fff3ae';
      p.g.beginPath();
      p.g.moveTo(tx, h * 0.19);
      p.g.lineTo(0, h * 0.06);
      p.g.lineTo(0, h * 0.24);
      p.g.closePath();
      p.g.fill();
      p.g.globalAlpha = 1;
      p.ridge((x) => h * 0.62 + Math.abs(x - tx) * 0.04, '#3b3446', h * 0.7);
      const by = Math.round(h * 0.78), bs = Math.max(3, Math.round(h * 0.07));
      for (let x = 0; x < w; x += bs) {
        p.rect(x, by, bs - 1, bs - 1, '#b5703c');
        p.rect(x, by + bs, bs - 1, bs - 1, '#8c5530');
        p.rect(x, by + 2 * bs, bs - 1, h, '#6b3f24');
      }
      p.rect(w * 0.3, by - bs * 2.2, bs * 3 - 1, bs - 1, '#d9a441');
      for (let i = 0; i < 4; i++) p.disc(w * 0.36 + i * bs * 1.3, by - bs * 3.4, Math.max(1, bs * 0.32), '#ffd84d');
      p.sprite(HERO, Math.round(w * 0.14), by - 7, { a: '#203a66', b: '#f0c9a0', c: '#e94f4f', d: '#2a2f3a' });
    },
    // Meteoro 99: an arcade shooter, its score line at the top
    meteoro(p, r) {
      const w = p.w, h = p.h;
      p.rect(0, 0, w, h, '#05060f');
      for (let i = 0; i < w * h / 40; i++) p.px(r() * w, r() * h, r() > 0.8 ? '#ffffff' : '#3d4a80');
      p.disc(w * 0.86, h * 0.86, h * 0.26, '#3d2f7a');
      p.disc(w * 0.82, h * 0.82, h * 0.2, '#5a47a8');
      p.rect(w * 0.6, h * 0.78, w * 0.4, 1, '#8f7be0');
      for (let row = 0; row < 3; row++) {
        for (let k = 0; k < 6; k++) p.sprite(DRONE, Math.round(w * 0.14 + k * w * 0.12 + row * 3), Math.round(h * 0.18 + row * h * 0.11), { a: ['#ff5d73', '#ffa24d', '#5ee6b8'][row], b: '#ffffff' });
      }
      for (let i = 0; i < 5; i++) p.rect(w * 0.47 + (r() - 0.5) * 4, h * 0.45 + i * h * 0.06, 1, 2, '#ffe66d');
      p.sprite(SHIP, Math.round(w * 0.47 - 3), Math.round(h * 0.82), { a: '#dfe6ff', b: '#6cb6ff', c: '#ff9a3c' });
      if (p.kind !== 'box') {
        p.text('1P 04210', 2, 2, '#f4f5f7');
        p.text('HI 50000', Math.round(w - 34), 2, '#ffd84d');
      }
    },
    // Ciudad Vértigo: night racing between neon towers
    vertigo(p, r) {
      const w = p.w, h = p.h, hz = h * 0.5;
      p.sky(0, hz, ['#120a2a', '#2a0f46', '#5b1a5f', '#a32b5f']);
      let x = 0;
      while (x < w) {
        const bw = 3 + Math.floor(r() * 6), bh = h * (0.12 + r() * 0.3);
        p.rect(x, hz - bh, bw, bh, '#140f26');
        for (let i = 0; i < bw * bh / 6; i++) p.px(x + 1 + r() * (bw - 2), hz - bh + 1 + r() * (bh - 2), r() > 0.5 ? '#ffd36b' : '#6ce3ff');
        x += bw + 1;
      }
      for (let y = Math.round(hz); y < h; y++) {
        const t = (y - hz) / (h - hz), half = w * (0.05 + t * 0.6);
        p.rect(0, y, w, 1, '#0c0b16');
        p.rect(w / 2 - half, y, half * 2, 1, '#1f1d2c');
        p.px(w / 2 - half, y, '#ff4fa3');
        p.px(w / 2 + half, y, '#ff4fa3');
        if (Math.floor(t * 14) % 2 === 0) p.px(w / 2, y, '#f4f5f7');
      }
      p.sprite(CAR, Math.round(w / 2 - 5), Math.round(h * 0.82), { a: '#e0344a', b: '#3a3f5a', c: '#ffd36b', d: '#111111' });
    },
    // Lumen y la Llave: a key glowing in the temple of a forest
    lumen(p, r) {
      const w = p.w, h = p.h;
      p.sky(0, h, ['#0d2a1e', '#16452f', '#246040', '#183c2a']);
      for (let i = 0; i < 18; i++) p.disc(r() * w, r() * h * 0.35, h * (0.06 + r() * 0.08), r() > 0.5 ? '#1f5a3a' : '#2c7048');
      p.g.globalAlpha = 0.16;
      for (let i = 0; i < 4; i++) {
        p.g.fillStyle = '#f6ffd0';
        p.g.beginPath();
        const sx = w * (0.2 + i * 0.18);
        p.g.moveTo(sx, 0); p.g.lineTo(sx + w * 0.05, 0); p.g.lineTo(sx + w * 0.22, h); p.g.lineTo(sx + w * 0.14, h);
        p.g.closePath();
        p.g.fill();
      }
      p.g.globalAlpha = 1;
      for (let s = 0; s < 4; s++) p.rect(w * (0.3 + s * 0.04), h * (0.62 + s * 0.08), w * (0.4 - s * 0.08), h * 0.08, s % 2 ? '#6f7c5e' : '#7f8c6c');
      p.disc(w * 0.5, h * 0.48, h * 0.12, '#3d5f3a');
      p.disc(w * 0.5, h * 0.48, h * 0.07, '#8f9f55');
      p.sprite(KEY, Math.round(w * 0.5 - 4), Math.round(h * 0.46), { a: '#ffd86b' });
      p.sprite(HERO, Math.round(w * 0.24), Math.round(h * 0.86 - 7), { a: '#6b3d1f', b: '#f0c9a0', c: '#d9c25a', d: '#2a2f3a' });
      p.disc(w * 0.24 + 7, h * 0.86 - 3, 1.2, '#ffe9a0');
    }
  };

  const cache = {};
  function scene(name, w, h, seed, kind) {
    const key = name + w + 'x' + h + ':' + (seed || 1) + (kind || '');
    if (!cache[key]) {
      const p = new Painter(w, h);
      p.kind = kind || 'frame';
      SCENES[name](p, rng(seed || 7));
      cache[key] = p.url();
    }
    return cache[key];
  }

  // ---------------------------------------------------------------- the catalogue (invented)
  // Box shapes by system, at the rows' height of 300 (Juegos: one row per system)
  const SYSTEMS = {
    snes: { name: 'Super Nintendo', short: 'SNES', box: [414, 300], frame: [8, 7], core: 'Snes9x', count: 48 },
    md: { name: 'Mega Drive', short: 'Mega Drive', box: [210, 300], frame: [4, 3], core: 'Genesis Plus GX', count: 61 },
    gba: { name: 'Game Boy Advance', short: 'GBA', box: [300, 300], frame: [3, 2], core: 'mGBA', count: 37 },
    ps1: { name: 'PlayStation', short: 'PlayStation', box: [300, 300], frame: [4, 3], core: 'PCSX ReARMed', count: 22 },
    arcade: { name: 'Recreativas', short: 'Recreativas', box: [400, 300], frame: [4, 3], core: 'FinalBurn Neo', count: 29 },
    nes: { name: 'NES', short: 'NES', box: [216, 300], frame: [8, 7], core: 'Nestopia', count: 40 },
    gb: { name: 'Game Boy', short: 'Game Boy', box: [276, 300], frame: [10, 9], core: 'Gambatte', count: 18 }
  };
  // Each game: its system, scene (and a hue turn for its box), year, players, genre, studio
  const GAMES = {
    isla: { title: 'Isla Bruma', sys: 'md', scene: 'isla', year: 1992, players: '1 jugador', genre: 'Aventura', dev: 'Estudio Marea', pub: 'MAREA' },
    paramo: { title: 'Brujas del Páramo', sys: 'snes', scene: 'paramo', year: 1995, players: '1 jugador', genre: 'Rol', dev: 'Bosque Nocturno', pub: 'NOCTURNO' },
    lumen: { title: 'Lumen y la Llave', sys: 'gba', scene: 'lumen', year: 2003, players: '1 jugador', genre: 'Aventura', dev: 'Taller Candil', pub: 'CANDIL' },
    meteoro: { title: 'Meteoro 99', sys: 'arcade', scene: 'meteoro', year: 1989, players: '1–2 jugadores', genre: 'Disparos', dev: 'Cometa', pub: 'COMETA' },
    vertigo: { title: 'Ciudad Vértigo', sys: 'ps1', scene: 'vertigo', year: 1998, players: '1–2 jugadores', genre: 'Carreras', dev: 'Neón Norte', pub: 'NEÓN' },
    faro: { title: 'Faro de Estaño', sys: 'snes', scene: 'faro', year: 1994, players: '1–2 jugadores', genre: 'Plataformas', dev: 'Estudio Marea', pub: 'MAREA' },
    rally: { title: 'Rally Cumbre', sys: 'snes', scene: 'vertigo', hue: 150, year: 1993, players: '1–2 jugadores', genre: 'Carreras', dev: 'Lince Digital', pub: 'LINCE' },
    pinguino: { title: 'Pingüino Cósmico', sys: 'snes', scene: 'meteoro', hue: 200, year: 1996, players: '1–2 jugadores', genre: 'Puzle', dev: 'Polo', pub: 'POLO' },
    nimbo: { title: 'Torre Nimbo', sys: 'snes', scene: 'isla', hue: 250, year: 1994, players: '1 jugador', genre: 'Acción', dev: 'Lince Digital', pub: 'LINCE' },
    avispa: { title: 'Turbo Avispa', sys: 'md', scene: 'meteoro', hue: 40, year: 1991, players: '1–2 jugadores', genre: 'Disparos', dev: 'Cometa', pub: 'COMETA' },
    punos: { title: 'Puños de Neón', sys: 'md', scene: 'vertigo', hue: 300, year: 1993, players: '1–2 jugadores', genre: 'Lucha', dev: 'Neón Norte', pub: 'NEÓN' },
    golem: { title: 'Golem de Arena', sys: 'md', scene: 'faro', hue: 60, year: 1992, players: '1 jugador', genre: 'Plataformas', dev: 'Taller Candil', pub: 'CANDIL' },
    roja: { title: 'Velocidad Roja', sys: 'md', scene: 'vertigo', hue: 20, year: 1994, players: '1–2 jugadores', genre: 'Carreras', dev: 'Lince Digital', pub: 'LINCE' },
    cero: { title: 'Bajo Cero', sys: 'md', scene: 'isla', hue: 170, year: 1993, players: '1–4 jugadores', genre: 'Deportes', dev: 'Polo', pub: 'POLO' },
    hoja: { title: 'Hoja Veloz', sys: 'md', scene: 'lumen', hue: 320, year: 1992, players: '1 jugador', genre: 'Acción', dev: 'Estudio Marea', pub: 'MAREA' },
    golemgba: { title: 'Pequeño Golem', sys: 'gba', scene: 'faro', hue: 110, year: 2004, players: '1 jugador', genre: 'Puzle', dev: 'Taller Candil', pub: 'CANDIL' },
    caravana: { title: 'Caravana Estelar', sys: 'gba', scene: 'paramo', hue: 200, year: 2002, players: '1 jugador', genre: 'Rol', dev: 'Bosque Nocturno', pub: 'NOCTURNO' },
    cartero: { title: 'Gato Cartero', sys: 'gba', scene: 'isla', hue: 300, year: 2005, players: '1 jugador', genre: 'Plataformas', dev: 'Polo', pub: 'POLO' },
    ola: { title: 'Ola Fantasma', sys: 'gba', scene: 'paramo', hue: 120, year: 2003, players: '1 jugador', genre: 'Aventura', dev: 'Bosque Nocturno', pub: 'NOCTURNO' },
    trenes: { title: 'Trenes de Papel', sys: 'gba', scene: 'faro', hue: 220, year: 2006, players: '1–2 jugadores', genre: 'Puzle', dev: 'Lince Digital', pub: 'LINCE' },
    ecos: { title: 'Ecos de Ceniza', sys: 'ps1', scene: 'paramo', hue: 330, year: 1999, players: '1 jugador', genre: 'Rol', dev: 'Bosque Nocturno', pub: 'NOCTURNO' },
    saltamontes: { title: 'Saltamontes', sys: 'ps1', scene: 'lumen', hue: 40, year: 1997, players: '1 jugador', genre: 'Plataformas', dev: 'Taller Candil', pub: 'CANDIL' },
    dragones: { title: 'Dragones de Latón', sys: 'arcade', scene: 'faro', hue: 180, year: 1991, players: '1–4 jugadores', genre: 'Lucha', dev: 'Cometa', pub: 'COMETA' },
    cohete: { title: 'Cohete Rojo', sys: 'arcade', scene: 'meteoro', hue: 320, year: 1987, players: '1–2 jugadores', genre: 'Disparos', dev: 'Cometa', pub: 'COMETA' },
    pirata: { title: 'Pico Pirata', sys: 'nes', scene: 'isla', hue: 20, year: 1988, players: '1 jugador', genre: 'Plataformas', dev: 'Lince Digital', pub: 'LINCE' },
    raton: { title: 'Ratón Cohete', sys: 'nes', scene: 'meteoro', hue: 90, year: 1990, players: '1–2 jugadores', genre: 'Acción', dev: 'Polo', pub: 'POLO' },
    cueva: { title: 'Cueva Clara', sys: 'gb', scene: 'lumen', hue: 60, year: 1990, players: '1 jugador', genre: 'Puzle', dev: 'Polo', pub: 'POLO' }
  };

  // Low resolutions per frame shape, the scale a console of that kind drew at
  const RES = { '16:9': [112, 63], '8:7': [64, 56], '4:3': [64, 48], '3:2': [60, 40], '10:9': [60, 54] };
  function frameRes(sys) {
    const f = SYSTEMS[sys].frame;
    return RES[f[0] + ':' + f[1]];
  }
  function seedOf(id) {
    let s = 0;
    for (const ch of id) s = (s * 31 + ch.charCodeAt(0)) >>> 0;
    return s || 1;
  }

  window.JUEGOS = {
    SYSTEMS: SYSTEMS,
    GAMES: GAMES,
    scene: scene,
    // A game's frame (a save's picture, an in-game shot) at its console's shape
    frame(id) {
      const g = GAMES[id], r = frameRes(g.sys);
      return scene(g.scene, r[0], r[1], seedOf(id));
    },
    // A 16:9 picture of the game, for a hero or a card
    wide(id, w, h) {
      const g = GAMES[id];
      return scene(g.scene, w || 112, h || 63, seedOf(id));
    },
    // The box's picture at its shape (low resolution: the box is drawn pixelated too)
    boxArt(id) {
      const g = GAMES[id], b = SYSTEMS[g.sys].box;
      const k = 300 / 56;
      return scene(g.scene, Math.round(b[0] / k), Math.round(b[1] / k), seedOf(id) + 3, 'box');
    },
    hue(id) { return GAMES[id].hue ? 'hue-rotate(' + GAMES[id].hue + 'deg)' : 'none'; },
    box(id) { return SYSTEMS[GAMES[id].sys].box; },
    // The rail's icons (24-unit paths, stroke 1.8, drawn at 32 px), Juegos a game pad
    ICONS: {
      search: ['M4.5 11a6.5 6.5 0 1 0 13 0 6.5 6.5 0 1 0-13 0', 'M16 16l4.5 4.5'],
      home: ['M3.5 10.5L12 4l8.5 6.5', 'M5.5 9.5V20h13V9.5', 'M10 20v-5.5h4V20'],
      mylist: ['M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z'],
      games: ['M7.2 6.5h9.6a4.2 4.2 0 0 1 4.1 3.4l1.1 5.6a2.6 2.6 0 0 1-4.6 2.1l-1.6-2.1H8.2l-1.6 2.1a2.6 2.6 0 0 1-4.6-2.1l1.1-5.6a4.2 4.2 0 0 1 4.1-3.4z',
              'M7.6 9.4v3.8', 'M5.7 11.3h3.8', 'M15.3 10.3a.9.9 0 1 0 1.8 0a.9.9 0 1 0-1.8 0', 'M17.4 12.6a.9.9 0 1 0 1.8 0a.9.9 0 1 0-1.8 0'],
      settings: ['M4 7h9M17 7h3M4 12h3M11 12h9M4 17h11M19 17h1', 'M13 7a2 2 0 1 0 4 0 2 2 0 1 0-4 0', 'M7 12a2 2 0 1 0 4 0 2 2 0 1 0-4 0', 'M15 17a2 2 0 1 0 4 0 2 2 0 1 0-4 0']
    },
    // The rail as the skin draws it (Rail in Includes.xml): 76x64 at 18, icons 32 at 40; Buscar,
    // Inicio and Mi lista at 393, 471 and 549 as today, Juegos one rail step lower at 627, Ajustes at
    // 968. The place on show at 10 % of the text colour, the focus a pill of the text colour with the
    // icon in the ink, zoomed 1.06
    rail(P, current, focus) {
      const places = [['search', 'Buscar', 393], ['home', 'Inicio', 471], ['mylist', 'Mi lista', 549], ['games', 'Juegos', 627], ['settings', 'Ajustes', 968]];
      return places.map((p) => {
        const here = p[0] === current, f = p[0] === focus;
        return { key: p[0], label: p[1], top: p[2], icon: this.ICONS[p[0]],
          bg: f ? P.text : (here ? P.selected : 'transparent'), fg: f ? P.ink : (here ? P.text : P.quiet),
          zoom: f ? 'scale(1.06)' : 'none' };
      });
    },
    // The page's colours as CSS variables, and the dark look (--d*) of what stays dark
    vars(T, mode, accent) {
      const P = Object.assign({}, T.modes[mode], { accent: T.accents[accent][mode] });
      const D = Object.assign({}, T.modes.dark, { accent: T.accents[accent].dark });
      const css = Object.entries(P).map(([k, v]) => '--' + k + ':' + v)
        .concat(Object.entries(D).map(([k, v]) => '--d' + k + ':' + v)).join('; ');
      const hex = P.ground.replace('#', '');
      const rgb = [0, 2, 4].map((i) => parseInt(hex.slice(i, i + 2), 16)).join(',');
      const fade = (a) => 'rgba(' + rgb + ',' + a + ')';
      return { P: P, D: D, css: css, fade: fade };
    }
  };
})();
