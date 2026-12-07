# -*- coding: utf-8 -*-
"""通过 CDP 导航、用 adb screencap 截图（CDP 截图对居中标题有渲染伪影）。"""
import json, time, urllib.request, subprocess, os
import websocket

ADB = r"C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe"
OUT = r"C:\Users\Administrator\Desktop\DiaryNative\.workbuddy\parity"

def page_ws():
    data = json.load(urllib.request.urlopen("http://127.0.0.1:9222/json"))
    return data[0]["webSocketDebuggerUrl"]

class CDP:
    def __init__(self):
        self.ws = websocket.create_connection(page_ws(), suppress_origin=True, timeout=30)
        self.i = 0
    def ev(self, expr):
        self.i += 1
        self.ws.send(json.dumps({"id": self.i, "method": "Runtime.evaluate",
                                 "params": {"expression": expr, "returnByValue": True, "awaitPromise": True}}))
        while True:
            m = json.loads(self.ws.recv())
            if m.get("id") == self.i:
                r = m.get("result", {})
                if "exceptionDetails" in r:
                    raise RuntimeError(str(r["exceptionDetails"])[:300])
                return r.get("result", {}).get("value")

def shot(name):
    time.sleep(0.6)
    with open(os.path.join(OUT, name), "wb") as f:
        subprocess.run([ADB, "exec-out", "screencap", "-p"], stdout=f, check=True)
    print("saved", name, os.path.getsize(os.path.join(OUT, name)))

c = CDP()

def click(text):
    js = """(()=>{const w=%s;const ns=[...document.querySelectorAll('button,.set-row,.set-link,a')];
      const f=n=>((n.getAttribute('aria-label')||'')+' '+(n.innerText||'')).replace(/\\s+/g,' ').trim();
      const h=ns.find(n=>f(n).startsWith(w)||f(n).includes(' '+w)); if(!h)return 'MISSING'; h.click(); return f(h).slice(0,20)})()""" % json.dumps(text)
    return c.ev(js)

def title():
    return c.ev("(document.querySelector('.sub-title h1, .topbar h1')||{}).innerText || ''")

if "settings" not in (c.ev("document.querySelector('.app')?.className") or ""):
    if click("返回") == "MISSING":
        pass
    time.sleep(0.8)
    if "settings" not in (c.ev("document.querySelector('.app')?.className") or ""):
        click("更多"); time.sleep(0.8); click("设置"); time.sleep(1.2)
print("settings:", title())
shot("r4-set-root.png")

pages = [("通知记忆", "r4-set-notif.png"), ("应用锁", "r4-set-applock.png"),
         ("显示与主题", "r4-set-personalization.png"), ("主题色", "r4-set-color.png"),
         ("自定义图标", "r4-set-icon.png"), ("自定义底栏", "r4-set-taborder.png")]
for label, fname in pages:
    print("click", label, "->", click(label))
    time.sleep(1.2)
    print("  opened:", title())
    shot(fname)
    click("返回"); time.sleep(1.0)

c.ws.close()
print("done")
