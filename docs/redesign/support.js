/*
 * Minimal stand-in for the design canvas runtime, so the static mockups in
 * this folder can be opened in a browser. It supports what these files use:
 * <x-dc>, <helmet>, {{ expressions }}, <sc-if>, <sc-for>, <dc-import> and a
 * Component class with renderVals().
 *
 * Serve the folder over HTTP (for example: python -m http.server) so that
 * <dc-import> can fetch the boards it embeds.
 */
(function () {
  'use strict';

  class DCLogic {
    constructor(props) {
      this.props = props || {};
    }

    renderVals() {
      return {};
    }
  }

  window.DCLogic = DCLogic;

  const WHOLE_EXPRESSION = /^\s*\{\{([\s\S]+?)\}\}\s*$/;
  const ANY_EXPRESSION = /\{\{([\s\S]+?)\}\}/g;

  function evaluate(expression, scope) {
    const names = Object.keys(scope).filter((name) => /^[A-Za-z_$][\w$]*$/.test(name));
    try {
      return new Function(...names, `return (${expression});`)(...names.map((name) => scope[name]));
    } catch (error) {
      console.warn('Could not evaluate', expression, error);
      return undefined;
    }
  }

  function interpolateText(text, scope) {
    return text.replace(ANY_EXPRESSION, (_, expression) => {
      const value = evaluate(expression, scope);
      return value === undefined || value === null ? '' : String(value);
    });
  }

  function interpolate(text, scope) {
    const whole = text.match(WHOLE_EXPRESSION);
    return whole ? evaluate(whole[1], scope) : interpolateText(text, scope);
  }

  function toCamelCase(name) {
    return name.replace(/-([a-z])/g, (_, letter) => letter.toUpperCase());
  }

  function readDefaults(script) {
    const defaults = {};
    if (!script || !script.dataset.props) {
      return defaults;
    }
    const declared = JSON.parse(script.dataset.props);
    for (const [name, spec] of Object.entries(declared)) {
      if (!name.startsWith('$') && spec && 'default' in spec) {
        defaults[name] = spec.default;
      }
    }
    return defaults;
  }

  function computeScope(script, props) {
    const merged = Object.assign(readDefaults(script), props);
    let values = {};
    if (script) {
      const Component = new Function('DCLogic', `${script.textContent}\nreturn Component;`)(DCLogic);
      values = new Component(merged).renderVals() || {};
    }
    return Object.assign({}, merged, values);
  }

  async function renderChildren(parent, scope, out) {
    for (const child of Array.from(parent.childNodes)) {
      await renderNode(child, scope, out);
    }
  }

  async function renderNode(node, scope, out) {
    if (node.nodeType === Node.TEXT_NODE) {
      out.appendChild(document.createTextNode(interpolateText(node.textContent, scope)));
      return;
    }
    if (node.nodeType !== Node.ELEMENT_NODE) {
      return;
    }

    const tag = node.localName;

    if (tag === 'helmet') {
      for (const child of Array.from(node.children)) {
        document.head.appendChild(document.importNode(child, true));
      }
      return;
    }

    if (tag === 'sc-if') {
      if (interpolate(node.getAttribute('value') || '', scope)) {
        await renderChildren(node, scope, out);
      }
      return;
    }

    if (tag === 'sc-for') {
      const list = interpolate(node.getAttribute('list') || '', scope) || [];
      const name = node.getAttribute('as') || 'item';
      for (let index = 0; index < list.length; index += 1) {
        await renderChildren(node, Object.assign({}, scope, { [name]: list[index], index }), out);
      }
      return;
    }

    if (tag === 'dc-import') {
      const props = {};
      for (const attribute of Array.from(node.attributes)) {
        if (attribute.name !== 'name' && !attribute.name.startsWith('hint-')) {
          props[toCamelCase(attribute.name)] = interpolate(attribute.value, scope);
        }
      }
      await renderBoard(`${node.getAttribute('name')}.dc.html`, props, out);
      return;
    }

    const copy = node.cloneNode(false);
    for (const attribute of Array.from(node.attributes)) {
      if (attribute.value.includes('{{')) {
        const value = interpolate(attribute.value, scope);
        if (value === false || value === undefined || value === null) {
          copy.removeAttribute(attribute.name);
        } else {
          copy.setAttribute(attribute.name, value === true ? '' : String(value));
        }
      }
    }
    if (tag === 'style' || tag === 'script') {
      copy.textContent = node.textContent;
    } else {
      await renderChildren(node, scope, copy);
    }
    out.appendChild(copy);
  }

  async function renderBoard(url, props, out) {
    try {
      const response = await fetch(url);
      const source = new DOMParser().parseFromString(await response.text(), 'text/html');
      const root = source.querySelector('x-dc');
      const script = source.querySelector('script[data-dc-script]');
      await renderChildren(root, computeScope(script, props), out);
    } catch (error) {
      console.warn(`Could not import ${url}. Serve this folder over HTTP to see imported boards.`, error);
    }
  }

  async function renderPage() {
    const style = document.createElement('style');
    style.textContent = 'x-dc{display:block}';
    document.head.appendChild(style);

    const root = document.querySelector('x-dc');
    const script = document.querySelector('script[data-dc-script]');
    if (root) {
      const out = document.createDocumentFragment();
      // A board's props may come in its address too (Tema.dc.html?screen=inicio&mode=light), as the
      // theme sheets embed their screens in frames
      const props = Object.fromEntries(new URLSearchParams(window.location.search));
      await renderChildren(root, computeScope(script, props), out);
      root.replaceChildren(out);
      await showPictures(root);
    }
    document.documentElement.dataset.dcReady = 'true';
  }

  // In the artifact the boards load their pictures as uploads (/_blob/<id>). Opened from the repo,
  // each upload is TMDb's public image it was made from (assets.json), so no picture is kept here.
  async function showPictures(root) {
    let assets = {};
    try {
      assets = await (await fetch('assets.json')).json();
    } catch (error) {
      console.warn('assets.json not found: the pictures stay blank', error);
      return;
    }
    const byBlob = {};
    for (const entry of Object.values(assets)) {
      byBlob[entry.blob] = entry.tmdb;
    }
    for (const image of Array.from(root.querySelectorAll('img[src^="/_blob/"]'))) {
      const url = byBlob[image.getAttribute('src')];
      if (url) {
        image.setAttribute('src', url);
      }
    }
    for (const element of Array.from(root.querySelectorAll('[style*="/_blob/"]'))) {
      element.setAttribute('style', element.getAttribute('style').replace(/\/_blob\/[0-9a-f]+/g, (blob) => byBlob[blob] || blob));
    }
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', renderPage);
  } else {
    renderPage();
  }
})();
