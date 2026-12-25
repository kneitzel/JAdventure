"""Private loopback form driver for disposable account servers."""
import html
import http.cookiejar
import re
import urllib.parse
import urllib.request


class Operator:
    """Sign in once and submit the same CSRF-protected forms as a browser."""

    def __init__(self, port, name, password):
        self.base = 'http://127.0.0.1:' + str(port)
        self.browser = urllib.request.build_opener(
            urllib.request.ProxyHandler({}), urllib.request.HTTPCookieProcessor(http.cookiejar.CookieJar()))
        self.csrf = None
        self.request('/')
        if not self.csrf:
            raise RuntimeError('Missing CSRF field on the login page')
        self.request('/login', login=name, password=password)

    def request(self, path, **fields):
        data = urllib.parse.urlencode(dict(fields, csrf=self.csrf)).encode() if fields else None
        with self.browser.open(self.base + path, data=data, timeout=15) as response:
            page = response.read().decode()
        match = re.search(r'name="csrf" value="([^"]+)"', page)
        if match:
            self.csrf = match[1]
        return page

    def metrics(self):
        return html.unescape(self.request('/admin').split('<pre id="metrics">')[1].split('</pre>')[0])

    def stop(self):
        if 'gesichert' not in self.request('/admin/stop', confirm='stop'):
            raise RuntimeError('No save confirmation')
