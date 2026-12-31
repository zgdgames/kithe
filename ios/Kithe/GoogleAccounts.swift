import Foundation
import Security
import WebKit

/// Google accounts for Kithe. Sign in once per account in a normal tab; Kithe
/// keeps that account's Google cookies, and the one marked active is put into
/// the browser, so Gmail, Drive, Docs, Sheets, Slides, Forms and the other
/// Google sites open already signed in.
///
/// The sign-in is only present while the page being loaded is one of Google's
/// account sites. For Google Search, YouTube and everything else it is taken
/// off, so that browsing is never tied to the account or added to its history.
final class GoogleAccounts {

    struct Account: Codable {
        var id: String
        var email: String
        var name: String
        var cookies: [Stored]
    }
    struct Stored: Codable {
        var name: String
        var value: String
        var domain: String
        var path: String
        var secure: Bool
        var expires: Double?
    }
    private struct Vault: Codable {
        var active: String?
        var accounts: [Account]
    }

    static let signInURL = URL(string: "https://accounts.google.com/ServiceLogin?service=mail&continue=https%3A%2F%2Fmail.google.com%2F")!

    private static let sites: Set<String> = [
        "accounts.google.com", "mail.google.com", "drive.google.com", "docs.google.com", "sheets.google.com",
        "slides.google.com", "forms.google.com", "calendar.google.com", "contacts.google.com", "meet.google.com",
        "keep.google.com", "sites.google.com", "script.google.com", "chat.google.com", "classroom.google.com",
        "myaccount.google.com", "admin.google.com", "photos.google.com", "ogs.google.com", "apis.google.com",
        "accounts.youtube.com",
    ]
    private static let keep: Set<String> = ["NID", "AEC", "CONSENT", "SOCS", "__Secure-ENID", "1P_JAR"]

    private let store: WKHTTPCookieStore
    private var installed = false
    private(set) var adding = false
    var onChange: ((String) -> Void)?

    init(store: WKHTTPCookieStore) {
        self.store = store
        store.getAllCookies { [weak self] cookies in
            self?.installed = cookies.contains(where: Self.isLogin)
        }
    }

    static func isAccountSite(host: String?, path: String) -> Bool {
        guard let host else { return false }
        if sites.contains(host) || host.hasSuffix(".googleusercontent.com") || host.hasSuffix(".clients6.google.com") { return true }
        if host == "www.google.com" {
            return ["/accounts", "/recaptcha", "/gsi", "/drive", "/a/"].contains(where: { path.hasPrefix($0) })
        }
        return false
    }
    private static func isGoogle(_ c: HTTPCookie) -> Bool {
        let d = c.domain.hasPrefix(".") ? String(c.domain.dropFirst()) : c.domain
        return d == "google.com" || d.hasSuffix(".google.com")
    }
    private static func isLogin(_ c: HTTPCookie) -> Bool {
        isGoogle(c) && ["SID", "__Secure-1PSID", "__Secure-3PSID"].contains(c.name)
    }

    // MARK: - Storage (Keychain)

    private func load() -> Vault {
        let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: "kithe-google",
                                kSecReturnData as String: true, kSecMatchLimit as String: kSecMatchLimitOne]
        var out: CFTypeRef?
        if SecItemCopyMatching(q as CFDictionary, &out) == errSecSuccess, let d = out as? Data,
           let v = try? JSONDecoder().decode(Vault.self, from: d) { return v }
        return Vault(active: nil, accounts: [])
    }
    private func save(_ v: Vault) {
        guard let d = try? JSONEncoder().encode(v) else { return }
        let base: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrAccount as String: "kithe-google"]
        SecItemDelete(base as CFDictionary)
        var add = base
        add[kSecValueData as String] = d
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(add as CFDictionary, nil)
    }

    func list() -> (accounts: [(id: String, email: String, name: String)], active: String?) {
        let d = load()
        return (d.accounts.map { ($0.id, $0.email, $0.name) }, d.active)
    }

    // MARK: - Cookies

    private func googleCookies(_ done: @escaping ([HTTPCookie]) -> Void) {
        store.getAllCookies { done($0.filter(Self.isGoogle)) }
    }
    private func clear(_ cookies: [HTTPCookie], _ done: @escaping () -> Void) {
        let group = DispatchGroup()
        for c in cookies where !Self.keep.contains(c.name) {
            group.enter()
            store.delete(c) { group.leave() }
        }
        group.notify(queue: .main, execute: done)
    }
    private func put(_ list: [Stored], _ done: @escaping () -> Void) {
        let group = DispatchGroup()
        for s in list {
            var props: [HTTPCookiePropertyKey: Any] = [.name: s.name, .value: s.value, .domain: s.domain, .path: s.path]
            if s.secure { props[.secure] = "TRUE" }
            if let e = s.expires { props[.expires] = Date(timeIntervalSince1970: e) }
            else { props[.expires] = Date().addingTimeInterval(63_072_000) }
            if let c = HTTPCookie(properties: props) { group.enter(); store.setCookie(c) { group.leave() } }
        }
        group.notify(queue: .main, execute: done)
    }
    private func stored(_ cookies: [HTTPCookie]) -> [Stored] {
        cookies.map { Stored(name: $0.name, value: $0.value, domain: $0.domain, path: $0.path, secure: $0.isSecure, expires: $0.expiresDate?.timeIntervalSince1970) }
    }

    /// Cookies rotate while signed in, so the active account's copy is kept fresh.
    func refresh(_ done: @escaping () -> Void = {}) {
        googleCookies { [weak self] cookies in
            guard let self, self.installed, cookies.contains(where: Self.isLogin) else { return done() }
            var d = self.load()
            if let i = d.accounts.firstIndex(where: { $0.id == d.active }) {
                d.accounts[i].cookies = self.stored(cookies)
                self.save(d)
            }
            done()
        }
    }

    /// Called before every page load: the account is only present on Google's account sites.
    func scope(for url: URL, _ done: @escaping () -> Void) {
        if adding { return done() }
        let host = url.host
        if Self.isAccountSite(host: host, path: url.path) {
            if installed { return done() }
            let d = load()
            guard let acct = d.accounts.first(where: { $0.id == d.active }) else { return done() }
            googleCookies { [weak self] cookies in
                guard let self else { return done() }
                if cookies.contains(where: Self.isLogin) { self.installed = true; return done() }
                self.put(acct.cookies) { self.installed = true; done() }
            }
        } else if let host, host.hasSuffix("google.com") || host.hasSuffix("youtube.com") {
            guard installed else { return done() }
            refresh { [weak self] in
                self?.googleCookies { cookies in
                    self?.clear(cookies) { self?.installed = false; done() }
                }
            }
        } else {
            done()
        }
    }

    // MARK: - Actions

    func beginAdd(_ done: @escaping () -> Void) {
        refresh { [weak self] in
            self?.googleCookies { cookies in
                self?.clear(cookies) { self?.installed = false; self?.adding = true; done() }
            }
        }
    }

    /// Called when a page finishes loading while adding: once the sign-in is there, the account is saved.
    func pageFinished() {
        guard adding else { return }
        googleCookies { [weak self] cookies in
            guard let self, cookies.contains(where: Self.isLogin) else { return }
            var request = URLRequest(url: URL(string: "https://accounts.google.com/ListAccounts?gpsia=1&source=ChromiumBrowser&json=standard")!)
            request.setValue(cookies.map { "\($0.name)=\($0.value)" }.joined(separator: "; "), forHTTPHeaderField: "Cookie")
            URLSession.shared.dataTask(with: request) { data, _, _ in
                guard let data, let text = String(data: data, encoding: .utf8),
                      let m = text.range(of: "\"[^\"@\\s]+@[^\"\\s]+\"", options: .regularExpression) else { return }
                let email = String(text[m]).trimmingCharacters(in: CharacterSet(charactersIn: "\""))
                var name = ""
                if let n = text.range(of: "\\[\"gaia\\.l\\.a\\.id\"\\s*,\\s*\"[^\"]*\"\\s*,\\s*\"[^\"]*\"", options: .regularExpression) {
                    name = String(text[n]).components(separatedBy: "\"").dropLast().last ?? ""
                }
                DispatchQueue.main.async {
                    guard self.adding else { return }
                    var d = self.load()
                    let stored = self.stored(cookies)
                    if let i = d.accounts.firstIndex(where: { $0.email == email }) {
                        d.accounts[i].cookies = stored
                        d.accounts[i].name = name.isEmpty ? d.accounts[i].name : name
                        d.active = d.accounts[i].id
                    } else {
                        let a = Account(id: String(Int(Date().timeIntervalSince1970 * 1000)), email: email, name: name, cookies: stored)
                        d.accounts.append(a)
                        d.active = a.id
                    }
                    self.save(d)
                    self.adding = false
                    self.installed = true
                    self.onChange?(email)
                }
            }.resume()
        }
    }

    func switchTo(_ id: String?, _ done: @escaping () -> Void) {
        refresh { [weak self] in
            self?.googleCookies { cookies in
                guard let self else { return }
                self.clear(cookies) {
                    var d = self.load()
                    self.installed = false
                    if let id, let acct = d.accounts.first(where: { $0.id == id }) {
                        d.active = id
                        self.save(d)
                        self.put(acct.cookies) { self.installed = true; done() }
                    } else {
                        d.active = nil
                        self.save(d)
                        done()
                    }
                }
            }
        }
    }

    func remove(_ id: String, _ done: @escaping () -> Void) {
        var d = load()
        d.accounts.removeAll { $0.id == id }
        if d.active == id {
            d.active = nil
            save(d)
            googleCookies { [weak self] cookies in self?.clear(cookies) { self?.installed = false; done() } }
        } else {
            save(d)
            done()
        }
    }
}
