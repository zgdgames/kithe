// Google accounts for Kithe. Sign in once per account in a normal tab; Kithe
// keeps that account's Google cookies, and the one marked active is what gets
// restored into the session, so Gmail, Drive, Docs, Sheets, Slides, Forms and
// the other Google sites open already signed in.
//
// The account is only ever sent to Google's account sites. Requests to Google
// Search, YouTube and everything else have the sign-in cookies taken off, so
// that browsing is never tied to the account or added to its Google history.
const fs = require('fs');
const path = require('path');
const { app, safeStorage, session } = require('electron');

const FILE = () => path.join(app.getPath('userData'), 'google-accounts.bin');

const SITES = [
  'accounts.google.com', 'mail.google.com', 'drive.google.com', 'docs.google.com', 'sheets.google.com',
  'slides.google.com', 'forms.google.com', 'calendar.google.com', 'contacts.google.com', 'meet.google.com',
  'keep.google.com', 'sites.google.com', 'script.google.com', 'chat.google.com', 'classroom.google.com',
  'myaccount.google.com', 'admin.google.com', 'photos.google.com', 'ogs.google.com', 'apis.google.com',
  'content.googleapis.com', 'docs.googleusercontent.com', 'clients6.google.com', 'people-pa.clients6.google.com',
  'accounts.youtube.com',
];
const SITE_SUFFIXES = ['.clients6.google.com', '.googleusercontent.com'];
const HARMLESS = new Set(['NID', 'AEC', 'CONSENT', 'SOCS', '__Secure-ENID', '1P_JAR']);

function isAccountSite(host, urlPath) {
  if (SITES.includes(host) || SITE_SUFFIXES.some((s) => host.endsWith(s))) return true;
  if (host === 'www.google.com') return /^\/(accounts|recaptcha|gsi|intl\/[^/]+\/gmail|drive|a\/)/.test(urlPath);
  return false;
}

function load() {
  try {
    const raw = fs.readFileSync(FILE());
    const text = safeStorage.isEncryptionAvailable() ? safeStorage.decryptString(raw) : raw.toString('utf8');
    return JSON.parse(text);
  } catch { return { active: null, accounts: [] }; }
}
function save(data) {
  const text = JSON.stringify(data);
  fs.writeFileSync(FILE(), safeStorage.isEncryptionAvailable() ? safeStorage.encryptString(text) : text, { mode: 0o600 });
}

const isGoogleCookie = (c) => /(^|\.)google\.com$/.test(c.domain.replace(/^\./, ''));
const isLoginCookie = (c) => ['SID', '__Secure-1PSID', '__Secure-3PSID'].includes(c.name);

async function googleCookies() {
  return (await session.defaultSession.cookies.get({})).filter(isGoogleCookie);
}
async function clearGoogleCookies() {
  for (const c of await googleCookies()) {
    const host = c.domain.replace(/^\./, '');
    await session.defaultSession.cookies.remove(`http${c.secure ? 's' : ''}://${host}${c.path}`, c.name).catch(() => {});
  }
}
async function restoreCookies(list) {
  for (const c of list) {
    const host = c.domain.replace(/^\./, '');
    const details = {
      url: `https://${host}${c.path}`, name: c.name, value: c.value, path: c.path,
      secure: c.secure, httpOnly: c.httpOnly, sameSite: c.sameSite,
    };
    if (!c.hostOnly) details.domain = c.domain;
    if (c.expirationDate) details.expirationDate = c.expirationDate;
    await session.defaultSession.cookies.set(details).catch(() => {});
  }
}

// Asks Google who is signed in (the same call Chrome makes) to label the account.
async function whoAmI() {
  try {
    const res = await session.defaultSession.fetch('https://accounts.google.com/ListAccounts?gpsia=1&source=ChromiumBrowser&json=standard');
    const text = await res.text();
    const m = text.match(/"([^"@\s]+@[^"\s]+)"/);
    const n = text.match(/\["gaia\.l\.a\.id"\s*,\s*"[^"]*"\s*,\s*"([^"]*)"/);
    return m ? { email: m[1], name: n ? n[1] : '' } : null;
  } catch { return null; }
}

const strip = (accounts) => accounts.map(({ id, email, name }) => ({ id, email, name }));

function init({ openTab, reloadGoogleTabs, notify }) {
  // Keep sign-in cookies off everything that isn't one of Google's account sites.
  session.defaultSession.webRequest.onBeforeSendHeaders(
    { urls: ['*://*.google.com/*', '*://google.com/*', '*://*.youtube.com/*', '*://*.googlevideo.com/*', '*://*.ytimg.com/*'] },
    (details, cb) => {
      const headers = details.requestHeaders;
      const key = Object.keys(headers).find((k) => k.toLowerCase() === 'cookie');
      if (key) {
        let u;
        try { u = new URL(details.url); } catch { return cb({ requestHeaders: headers }); }
        if (!isAccountSite(u.hostname, u.pathname)) {
          const kept = headers[key].split(/;\s*/).filter((p) => HARMLESS.has(p.split('=')[0]));
          if (kept.length) headers[key] = kept.join('; '); else delete headers[key];
        }
      }
      cb({ requestHeaders: headers });
    }
  );

  let adding = null;
  async function finishAdd() {
    if (!adding) return;
    const cookies = await googleCookies();
    if (!cookies.some(isLoginCookie)) return;
    const who = await whoAmI();
    if (!who) return;
    clearInterval(adding);
    adding = null;
    const data = load();
    let acct = data.accounts.find((a) => a.email === who.email);
    if (!acct) { acct = { id: String(Date.now()), email: who.email, name: who.name }; data.accounts.push(acct); }
    acct.cookies = cookies;
    acct.name = who.name || acct.name;
    data.active = acct.id;
    save(data);
    notify({ email: acct.email });
  }

  // On start-up, put the active account's cookies back (they were kept at last save).
  (async () => {
    const data = load();
    const acct = data.accounts.find((a) => a.id === data.active);
    if (acct && !(await googleCookies()).some(isLoginCookie)) await restoreCookies(acct.cookies);
  })();

  // Cookies rotate while signed in, so the active account is re-saved now and then.
  const refresh = async () => {
    const data = load();
    const acct = data.accounts.find((a) => a.id === data.active);
    if (!acct) return;
    const cookies = await googleCookies();
    if (cookies.some(isLoginCookie)) { acct.cookies = cookies; save(data); }
  };
  setInterval(refresh, 60000);
  app.on('before-quit', () => { refresh(); });

  return {
    list: () => { const d = load(); return { accounts: strip(d.accounts), active: d.active }; },
    async add() {
      await refresh();
      await clearGoogleCookies();
      openTab('https://accounts.google.com/ServiceLogin?service=mail&continue=https%3A%2F%2Fmail.google.com%2F');
      clearInterval(adding);
      adding = setInterval(finishAdd, 2000);
      setTimeout(() => { if (adding) { clearInterval(adding); adding = null; } }, 15 * 60 * 1000);
      return true;
    },
    async switchTo(id) {
      await refresh();
      const data = load();
      const acct = data.accounts.find((a) => a.id === id);
      await clearGoogleCookies();
      if (acct) await restoreCookies(acct.cookies);
      data.active = acct ? acct.id : null;
      save(data);
      reloadGoogleTabs();
      return true;
    },
    async remove(id) {
      const data = load();
      const wasActive = data.active === id;
      data.accounts = data.accounts.filter((a) => a.id !== id);
      if (wasActive) { data.active = null; await clearGoogleCookies(); reloadGoogleTabs(); }
      save(data);
      return true;
    },
  };
}

module.exports = { init, isAccountSite };
