// Hidden Kithe engine for the Bolide Assistant: runs searches in invisible Kithe windows and returns the answer text.
// Started with: kithe --assistant-engine
const { app, BrowserWindow } = require('electron');
const http = require('http');

const PORT = 47732;
const UA = 'Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36';
const AIO_JS = "(function(){(function(){var w=document.createTreeWalker(document.body,4),n,l=[];while((n=w.nextNode())){if(/^\\s*(\\[Highlight (start|end)\\]|\\uE000|\\uE001)\\s*$/i.test(n.nodeValue))l.push(n);}l.forEach(function(n){var c=/start|\\uE000/i.test(n.nodeValue)?'\\uE000':'\\uE001',p=n.parentElement;if(n.nodeValue!==c)n.nodeValue=c;while(p&&p.tagName!=='MARK'&&p.textContent.trim()===c){p.style.setProperty('display','inline','important');p.style.setProperty('position','static','important');p.style.setProperty('width','auto','important');p.style.setProperty('height','auto','important');p=p.parentElement;}});})();document.querySelectorAll('style,script,noscript').forEach(function(x){x.remove()});function clean(t){return (t||'').replace(/\\[Highlight start\\]/gi,'\\uE000').replace(/\\[Highlight end\\]/gi,'\\uE001').replace(/\\s+/g,' ').replace(/\\uE000\\s+/g,'\\uE000').replace(/\\s+\\uE001/g,'\\uE001').replace(/\\uE001 (?=[.,;:!?])/g,'\\uE001').trim();}var all=document.querySelectorAll('h1,h2,h3,div,span');var hdr=null;for(var i=0;i<all.length;i++){var e=all[i];if(e.children.length<=1&&/^AI Overview$/i.test(clean(e.textContent))){hdr=e;break;}}if(hdr){var n=hdr;for(var k=0;k<9&&n.parentElement;k++){n=n.parentElement;var t=clean(n.innerText);if(t.length>200&&t.length<6000){return JSON.stringify({kind:'aio',text:t});}}}var w=document.querySelector('#wob_tm');if(w){var loc=document.querySelector('#wob_loc'),dc=document.querySelector('#wob_dc');return JSON.stringify({kind:'snippet',text:'In '+(loc?clean(loc.innerText):'your area')+', it is '+clean(w.innerText)+' degrees and '+(dc?clean(dc.innerText):'')+'.'});}var cw=document.querySelector('#cwos,.qv3Wpe');if(cw&&clean(cw.innerText))return JSON.stringify({kind:'snippet',text:'The answer is '+clean(cw.innerText)});var sn=document.querySelector('[data-attrid=\"wa:/description\"],[data-attrid=\"description\"],.hgKElc,.Z0LcW,.IZ6rdc,.kno-rdesc span');if(sn&&clean(sn.innerText).length>10)return JSON.stringify({kind:'snippet',text:clean(sn.innerText)});return JSON.stringify({kind:'none',text:''});})()";
const LINES_JS = "(function(){(function(){var w=document.createTreeWalker(document.body,4),n,l=[];while((n=w.nextNode())){if(/^\\s*(\\[Highlight (start|end)\\]|\\uE000|\\uE001)\\s*$/i.test(n.nodeValue))l.push(n);}l.forEach(function(n){var c=/start|\\uE000/i.test(n.nodeValue)?'\\uE000':'\\uE001',p=n.parentElement;if(n.nodeValue!==c)n.nodeValue=c;while(p&&p.tagName!=='MARK'&&p.textContent.trim()===c){p.style.setProperty('display','inline','important');p.style.setProperty('position','static','important');p.style.setProperty('width','auto','important');p.style.setProperty('height','auto','important');p=p.parentElement;}});})();[].forEach.call(document.querySelectorAll('button,[role=button],a'),function(b){var t=(b.innerText||'').trim();var al=b.getAttribute('aria-label')||'';if(/related results|\\(\\+\\d+\\)/i.test(al)||/(^|\\s)\\+\\d+$/.test(t)||/^\\(?\\+\\d+\\)?$/.test(t))b.style.display='none';});return JSON.stringify((document.body?document.body.innerText:'').replace(/\\[Highlight start\\]/gi,'\\uE000').replace(/\\[Highlight end\\]/gi,'\\uE001').split('\\n').map(function(x){return x.trim();}).filter(Boolean));})()";
const ANSWER_JS = "(function(q,base){(function(){var w=document.createTreeWalker(document.body,4),n,l=[];while((n=w.nextNode())){if(/^\\s*(\\[Highlight (start|end)\\]|\\uE000|\\uE001)\\s*$/i.test(n.nodeValue))l.push(n);}l.forEach(function(n){var c=/start|\\uE000/i.test(n.nodeValue)?'\\uE000':'\\uE001',p=n.parentElement;if(n.nodeValue!==c)n.nodeValue=c;while(p&&p.tagName!=='MARK'&&p.textContent.trim()===c){p.style.setProperty('display','inline','important');p.style.setProperty('position','static','important');p.style.setProperty('width','auto','important');p.style.setProperty('height','auto','important');p=p.parentElement;}});})();[].forEach.call(document.querySelectorAll('button,[role=button],a'),function(b){var t=(b.innerText||'').trim();var al=b.getAttribute('aria-label')||'';if(/related results|\\(\\+\\d+\\)/i.test(al)||/(^|\\s)\\+\\d+$/.test(t)||/^\\(?\\+\\d+\\)?$/.test(t))b.style.display='none';});function n(x){return (x||'').toLowerCase().replace(/[\\s?!.,]+$/,'').replace(/\\s+/g,' ').trim();}var lines=(document.body?document.body.innerText:'').replace(/\\[Highlight start\\]/gi,'\\uE000').replace(/\\[Highlight end\\]/gi,'\\uE001').split('\\n').map(function(x){return x.trim();}).filter(Boolean);var end=/^(Add files and tools|Ask about|Ask anything|Ask a follow|Follow-up|AI can make mistakes|AI Mode response is ready|Microphone|Transcribing\\.\\.\\.|Upload image|My Ad Center)/i;var skip=/^(Show all|Show more|Show less|Copy|Share|Shared|Good response|Bad response|Sources?|Retry|Send|Stop|Thinking.*|Searching.*|Looking.*|Working.*|Generating.*|AI Mode is thinking.*|AI Mode reply for.*|AI Mode Conversation.*|\\d+ files?|AI Mode|Sign in|Feedback|Dive deeper.*|AI responses may include mistakes.*|[A-Za-z0-9 .&|\\u00b7'-]+ \\+\\d+)$/i;var idx=-1;for(var i=0;i<lines.length;i++){if(n(lines[i])===n(q))idx=i;}var out=[];if(idx>=0){for(var j=idx+1;j<lines.length;j++){if(end.test(lines[j]))break;if(skip.test(lines[j]))continue;out.push(lines[j]);}}if(!out.length&&base){var seen={};base.forEach(function(b){seen[b]=1;});for(var k=0;k<lines.length;k++){var l=lines[k];if(seen[l]||end.test(l)||skip.test(l)||n(l)===n(q))continue;out.push(l);}}return out.join('\\n').replace(/\\uE000\\s+/g,'\\uE000').replace(/\\s+\\uE001/g,'\\uE001');})";
const SEND_JS = "(function(q){var vis=function(x){return x.offsetParent!==null;};var ta=[].slice.call(document.querySelectorAll('textarea')).filter(vis)[0];if(!ta){var c=[].slice.call(document.querySelectorAll('[contenteditable=true]')).filter(vis)[0];if(!c)return 'noinput';c.focus();document.execCommand('insertText',false,q);}else{ta.focus();var set=Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype,'value').set;set.call(ta,q);ta.dispatchEvent(new Event('input',{bubbles:true}));ta.dispatchEvent(new Event('change',{bubbles:true}));}var tries=0;(function go(){var b=[].slice.call(document.querySelectorAll('button,[role=button]')).filter(function(x){return /^(send|submit)/i.test((x.getAttribute('aria-label')||x.innerText||'').trim())&&vis(x)&&!x.disabled;})[0];if(b){b.click();return;}if(++tries<6){setTimeout(go,40);return;}var t=ta||document.activeElement;['keydown','keypress','keyup'].forEach(function(nm){t.dispatchEvent(new KeyboardEvent(nm,{key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true}));});})();return 'ok';})";
const BUSY_JS = "(function(){var vis=function(x){return x.offsetParent!==null;};if(/is thinking about your query/i.test(document.body?document.body.innerText:''))return true;return [].slice.call(document.querySelectorAll('button,[role=button]')).some(function(x){return vis(x)&&/^stop\\b/i.test((x.getAttribute('aria-label')||x.innerText||'').trim());});})()";
const FAST_JS = "(function(){var vis=function(x){return x.offsetParent!==null;};function txt(x){return ((x.getAttribute('aria-label')||'')+' '+(x.innerText||'')).trim();}var q='button,[role=button],[role=menuitem],[role=option],[role=radio],[role=menuitemradio]';var els=[].slice.call(document.querySelectorAll(q)).filter(vis);var fast=els.filter(function(x){return /^fast\\b/i.test(txt(x));})[0];if(fast){fast.click();return 'fast';}var picker=els.filter(function(x){return /(model|thinking|mode).*(pro|fast|thinking)|^(pro|thinking)$/i.test(txt(x));})[0];if(picker){picker.click();setTimeout(function(){var o=[].slice.call(document.querySelectorAll(q)).filter(vis).filter(function(x){return /^fast\\b/i.test(txt(x));})[0];if(o)o.click();},250);return 'picker';}return 'none';})()";
const ATTACH_JS = "(function(b64){var inp=document.querySelector('input[type=file]');if(!inp)return 'noinput';var bin=atob(b64),arr=new Uint8Array(bin.length);for(var i=0;i<bin.length;i++)arr[i]=bin.charCodeAt(i);var f=new File([arr],'screen.jpg',{type:'image/jpeg'});var dt=new DataTransfer();dt.items.add(f);inp.files=dt.files;inp.dispatchEvent(new Event('change',{bubbles:true}));inp.dispatchEvent(new Event('input',{bubbles:true}));return 'ok';})";
const READY_JS = "document.readyState==='complete'&&!!document.querySelector('textarea,[contenteditable=true]')";

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const sessions = new Map();

const GOOGLE_PAGE = (u) => { try { const x = new URL(u); return x.protocol === 'https:' && (x.hostname === 'www.google.com' || x.hostname === 'google.com' || x.hostname === 'consent.google.com') && (x.hostname === 'consent.google.com' || /^\/(search|async\/|complete\/|_\/|gen_204|generate_204)/.test(x.pathname)); } catch (e) { return false; } };
const GOOGLE_RES = (u) => { try { const x = new URL(u); if (x.protocol === 'data:' || x.protocol === 'blob:') return true; const h = x.hostname; return x.protocol === 'https:' && (h === 'google.com' || h.endsWith('.google.com') || h === 'gstatic.com' || h.endsWith('.gstatic.com') || h.endsWith('.googleapis.com') || h.endsWith('.googleusercontent.com') || h.endsWith('.ggpht.com')); } catch (e) { return false; } };

function lockDown(win) {
  const wc = win.webContents;
  wc.setWindowOpenHandler(() => ({ action: 'deny' }));
  wc.on('will-navigate', (e, url) => { if (!GOOGLE_PAGE(url)) e.preventDefault(); });
  wc.on('will-redirect', (e, url) => { if (!GOOGLE_PAGE(url)) e.preventDefault(); });
  wc.session.on('will-download', (e) => e.preventDefault());
  wc.session.webRequest.onBeforeRequest((d, cb) => {
    if (d.resourceType === 'mainFrame') return cb({ cancel: !GOOGLE_PAGE(d.url) });
    if (d.resourceType === 'image' || d.resourceType === 'media' || d.resourceType === 'font') return cb({ cancel: !/^data:/.test(d.url) });
    cb({ cancel: !GOOGLE_RES(d.url) });
  });
}

function hiddenWindow() {
  const win = new BrowserWindow({ show: false, width: 412, height: 915, webPreferences: { sandbox: true, contextIsolation: true, backgroundThrottling: false } });
  win.webContents.setUserAgent(UA);
  win.webContents.setAudioMuted(true);
  lockDown(win);
  return win;
}

const run = (win, code) => Promise.race([win.webContents.executeJavaScript(code, true).catch(() => ''), new Promise((r) => setTimeout(() => r(''), 3000))]);

async function classic(query) {
  const win = hiddenWindow();
  try {
    win.loadURL('https://www.google.com/search?hl=en&q=' + encodeURIComponent(query)).catch(() => {});
    const t0 = Date.now();
    let last = { kind: 'none', text: '' };
    while (Date.now() - t0 < 20000) {
      await sleep(1000);
      let o;
      try { o = JSON.parse(await run(win, AIO_JS)); } catch (e) { continue; }
      last = o;
      if (o.kind === 'aio') break;
      if (Date.now() - t0 > 8000 && o.kind !== 'none') break;
    }
    return last;
  } finally { if (!win.isDestroyed()) win.destroy(); }
}

const sentences = (t) => (t.match(/[.!?]\uE001?(?=\s+[A-Z0-9"'\uE000])/g) || []).length;

class AiMode {
  constructor() { this.win = null; this.started = false; this.prev = ''; this.baseline = 'null'; this.last = Date.now(); }
  async ready(win) {
    for (let i = 0; i < 150; i++) { if (win.isDestroyed()) return; if (await run(win, READY_JS) === true) return; await sleep(40); }
  }
  async ask(q, shot) {
    this.last = Date.now();
    if (!this.win || this.win.isDestroyed()) { this.win = hiddenWindow(); this.started = false; }
    const win = this.win;
    const deadline = Date.now() + 40000;
    if (!this.started) {
      this.started = true;
      win.loadURL('https://www.google.com/search?hl=en&udm=50').catch(() => {});
      await this.ready(win);
      run(win, FAST_JS);
    }
    if (!this.asked) {
      this.asked = true;
      await this.ready(win);
      if (shot) { await run(win, ATTACH_JS + '(' + JSON.stringify(shot) + ')'); await sleep(500); }
    }
    this.baseline = (await run(win, LINES_JS)) || 'null';
    const r = await run(win, SEND_JS + '(' + JSON.stringify(q) + ')');
    if (String(r).includes('noinput')) { this.started = false; return { kind: 'none', text: '' }; }
    let prevText = '', stable = 0, text = '';
    await sleep(100);
    while (Date.now() < deadline) {
      let base = 'null';
      try { base = this.baseline || 'null'; JSON.parse(base); } catch (e) { base = 'null'; }
      const o = await run(win, '(function(){return JSON.stringify({t:' + ANSWER_JS + '(' + JSON.stringify(q) + ',' + base + '),b:' + BUSY_JS + '});})()');
      let busy = false;
      try { const j = JSON.parse(o); text = String(j.t || '').trim(); busy = !!j.b; } catch (e) { text = ''; }
      if (text.length > 25 && text !== this.prev) {
        if (text === prevText) stable++; else { stable = 0; prevText = text; }
        const enough = (text.length >= 90 && /[.!?]\uE001?\s*$/.test(text) && stable >= 2) || sentences(text) >= 3 || (text.length >= 320 && /[.!?]\uE001?\s*$/.test(text));
        const whole = /[.!?:)"”]\uE001?\s*$/.test(text);
        if (enough || (whole && ((!busy && stable >= 3) || stable >= 7)) || stable >= 25) { this.prev = text; return { kind: 'aimode', text }; }
      }
      await sleep(100);
    }
    if (text.length > 25 && text !== this.prev) { this.prev = text; return { kind: 'aimode', text }; }
    return { kind: 'none', text: '' };
  }
  destroy() { if (this.win && !this.win.isDestroyed()) this.win.destroy(); this.win = null; }
}

let spare = null;
async function warm() {
  if (spare || !app.isReady()) return;
  const m = new AiMode();
  spare = m;
  m.win = hiddenWindow();
  m.started = true;
  m.win.loadURL('https://www.google.com/search?hl=en&udm=50').catch(() => {});
  await m.ready(m.win);
  run(m.win, FAST_JS);
}

async function ask(sessionId, q, shot) {
  let s = sessions.get(sessionId);
  if (!s) {
    s = spare && spare.win && !spare.win.isDestroyed() ? spare : new AiMode();
    if (s === spare) spare = null;
    sessions.set(sessionId, s);
    setTimeout(warm, 500);
  }
  let r = await s.ask(q, shot);
  if (r.kind === 'aimode') return r;
  return classic(q);
}

function start() {
  app.on('window-all-closed', (e) => e.preventDefault());
  app.whenReady().then(() => {
    warm();
    let lastRequest = Date.now();
    http.createServer((req, res) => {
      if (req.headers.origin || (req.headers['sec-fetch-site'] && req.headers['sec-fetch-site'] !== 'none') || !/^(127\.0\.0\.1|localhost)(:\d+)?$/.test(req.headers.host || '')) { res.writeHead(403); return res.end(); }
      let body = '';
      req.on('data', (d) => (body += d));
      req.on('end', async () => {
        lastRequest = Date.now();
        const send = (o) => { res.writeHead(200, { 'content-type': 'application/json' }); res.end(JSON.stringify(o)); };
        try {
          if (req.url === '/ping') return send({ ok: true });
          const b = JSON.parse(body || '{}');
          if (req.url === '/ask') return send(await ask(String(b.session || 'default'), String(b.q || ''), b.shot ? String(b.shot) : ''));
          if (req.url === '/close') { const s = sessions.get(b.session); if (s) { s.destroy(); sessions.delete(b.session); } return send({ ok: true }); }
          if (req.url === '/quit') { send({ ok: true }); return setTimeout(() => app.quit(), 100); }
          send({ error: 'unknown' });
        } catch (e) { send({ error: String(e && e.message || e) }); }
      });
    }).listen(PORT, '127.0.0.1');
    setInterval(() => {
      if (!sessions.size && Date.now() - lastRequest > 20 * 60000) app.quit();
      for (const [id, s] of sessions) if (Date.now() - s.last > 40 * 60000) { s.destroy(); sessions.delete(id); }
    }, 60000);
  });
}

module.exports = { start };
