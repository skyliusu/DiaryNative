# -*- coding: utf-8 -*-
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
            raise RuntimeError(r["exceptionDetails"])
        return r.get("result", {}).get("value")
    def shot(self, path):
        r = self.s("Page.captureScreenshot", format="png")
        open(path, "wb").write(base64.b64decode(r["data"]))
        print("saved", path, os.path.getsize(path))

c = CDP()
print("url:", c.ev("location.href"))
print("root:", c.ev("document.querySelector('.app,.paper,.options-page')?.className"))

def click_text(text, tag=None):
    js = """
    (() => {
      const want = %s;
      const nodes = [...document.querySelectorAll('button, a, div[role=button], .menu-row, .set-row, .set-link, .round-btn')];
      const hit = nodes.find(n => (n.innerText||'').replace(/\\s+/g,' ').trim().startsWith(want));
      if (!hit) return 'MISSING';
      hit.click();
      return hit.className;
    })()
    """ % json.dumps(text)
    return c.ev(js)

def wait_for(expr, timeout=6.0):
    end = time.time() + timeout
    while time.time() < end:
        try:
            if c.ev(expr):
                return True
        except Exception:
            pass
        time.sleep(0.25)
    return False

# 1) 进入设置（若当前不在）
if not c.ev("!!document.querySelector('.options-page, .app.settings')"):
    if not wait_for("!!document.querySelector('.tabbar, .app')"):
        pass
    click_text("更多")
    time.sleep(0.7)
    click_text("设置")
    time.sleep(1.0)
print("settings page:", c.ev("!!document.querySelector('.app.settings, .options-page')"))
print("settings title:", c.ev("(document.querySelector('.options-title, .sub-title h1, .topbar h1')||{}).innerText || ''"))

# 2) AI 功能
r = click_text("AI 功能")
print("click AI ->", r)
time.sleep(1.2)
print("ai page:", c.ev("(document.querySelector('.sub-title h1, .topbar h1')||{}).innerText || ''"))
c.shot(r"C:\Users\Administrator\Desktop\DiaryNative\.workbuddy\parity\rust-set-ai-new.png")

# 3) 返回设置
r = click_text("返回")
print("back ->", r)
time.sleep(1.0)

# 4) 隐私记忆
r = click_text("隐私记忆")
print("click privacy ->", r)
time.sleep(1.2)
print("privacy page:", c.ev("(document.querySelector('.sub-title h1, .topbar h1')||{}).innerText || ''"))
c.shot(r"C:\Users\Administrator\Desktop\DiaryNative\.workbuddy\parity\rust-set-privacy-new.png")
c.ws.close()
