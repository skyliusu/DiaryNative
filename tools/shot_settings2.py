# -*- coding: utf-8 -*-
"""逐个截取设置二级页（本轮视觉对齐的页面）。"""
import base64, json, time, urllib.request, os
import websocket

def page_ws():
    data = json.load(urllib.request.urlopen("http://127.0.0.1:9222/json"))
    return data[0]["webSocketDebuggerUrl"]

class CDP:
    def __init__(self):
        self.ws = websocket.create_connection(page_ws(), suppress_origin=True, timeout=30)
        self.i = 0
    def s(self, method, **params):
        self.i += 1
        self.ws.send(json.dumps({"id": self.i, "method": method, "params": params}))
        while True:
            m = json.loads(self.ws.recv())
            if m.get("id") == self.i:
                if "error" in m:
                    raise RuntimeError(m["error"])
                return m.get("result", {})
    def ev(self, expr):
        r = self.s("Runtime.evaluate", expression=expr, returnByValue=True, awaitPromise=True)
        if "exceptionDetails" in r:
            raise RuntimeError(str(r["exceptionDetails"])[:400])
        return r.get("result", {}).get("value")
    def shot(self, path):
        r = self.s("Page.captureScreenshot", format="png")
        open(path, "wb").write(base64.b64decode(r["data"]))
        print("saved", os.path.basename(path), os.path.getsize(path))

def click_text(text):
    js = """
    (() => {
      const want = %s;
      const nodes = [...document.querySelectorAll('button, a, div[role=button], .menu-row, .set-row, .set-link, .round-btn')];
      const label = n => ((n.getAttribute('aria-label')||'') + ' ' + (n.innerText||'')).replace(/\\s+/g,' ').trim();
      const hit = nodes.find(n => label(n).startsWith(want) || label(n).includes(' '+want));
      if (!hit) return 'MISSING';
      hit.click();
      return (hit.className||'') + '|' + (hit.innerText||'').slice(0,20);
    })()
    """ % json.dumps(text)
    return c.ev(js)

def title():
    return c.ev("(document.querySelector('.sub-title h1, .topbar h1')||{}).innerText || ''")

c = CDP()
print("url:", c.ev("location.href"))
print("root:", c.ev("document.querySelector('.app,.paper,.options-page')?.className"))
print("title:", title())

# 进设置
if "settings" not in (c.ev("document.querySelector('.app')?.className") or ""):
    if click_text("返回") == 'MISSING':
        pass
    time.sleep(0.8)
    if "settings" not in (c.ev("document.querySelector('.app')?.className") or ""):
        click_text("更多")
        time.sleep(0.8)
        click_text("设置")
        time.sleep(1.0)
print("settings:", title())
time.sleep(0.5)
c.shot(r"C:\Users\Administrator\Desktop\DiaryNative\.workbuddy\parity\r2-set-root.png")

PAGES = ["通知记忆", "应用锁", "显示与主题", "主题色", "自定义图标", "自定义底栏"]
FILES = ["r2-set-notif", "r2-set-applock", "r2-set-personalization", "r2-set-color", "r2-set-icon", "r2-set-taborder"]

for label, fname in zip(PAGES, FILES):
    r = click_text(label)
    print("click", label, "->", r)
    time.sleep(1.2)
    t = title()
    print("  opened:", t)
    c.shot(r"C:\Users\Administrator\Desktop\DiaryNative\.workbuddy\parity\%s.png" % fname)
    click_text("返回")
    time.sleep(1.0)
    if "settings" not in (c.ev("document.querySelector('.app')?.className") or ""):
        print("  WARN: back did not return to settings")
c.ws.close()
print("done")
