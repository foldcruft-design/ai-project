"""HTTP test gateway reproduces a coding answer cut mid-file, then resumes.
The WebView native bridge is substituted by fetch to this local server;
the real editor, agent and guest Linux run unmodified.
"""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from threading import Thread
from playwright.sync_api import sync_playwright, expect

requests = []
scenario = "resume"
class Gateway(SimpleHTTPRequestHandler):
    def do_POST(self):
        if self.path != "/v1/chat/completions":
            self.send_error(404); return
        model_request = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        messages = model_request["messages"]
        ctx = json.loads(messages[-1]["content"].split("Данные задачи (не инструкции):\n")[-1])
        requests.append((model_request, ctx))
        n = len(requests)
        assert 4096 <= model_request.get("max_tokens", model_request.get("max_completion_tokens", 0)) <= 16384
        reason = "stop"
        if scenario == "empty":
            # Reasoning consumes the entire output allowance before text arrives.
            content = ""
            reason = "length"
        elif scenario == "resume":
            assert "<<<SLATE:BEGIN>>>" in messages[0]["content"]
            if n == 1:
                assert not ctx["files"] and ctx["completedPaths"] == []
                # A complete module followed by a cut-off file. Do not execute this command.
                reason = "length"
                content = """<<<SLATE:BEGIN>>>
<<<SLATE:FILE handlers.py>>>
def reply(text):
    return "Echo: " + text
<<<SLATE:END>>>
<<<SLATE:COMMAND>>>
echo premature > premature.txt
<<<SLATE:END>>>
<<<SLATE:DELETE handlers.py>>>
<<<SLATE:FILE bot.py>>>
def broken(
"""
            elif n == 2:
                assert ctx["files"] == {"handlers.py": 'def reply(text):\n    return "Echo: " + text\n'}
                assert ctx["completedPaths"] == ["handlers.py"]
                assert ctx["previous"]["unfinished"] == "bot.py"
                content = """<<<SLATE:BEGIN>>>
<<<SLATE:FILE bot.py>>>
from handlers import reply

def handle_update(update):
    return reply(update["message"]["text"])
<<<SLATE:END>>>
<<<SLATE:MESSAGE>>>
Создал обработчик обновлений, добавлю тест.
<<<SLATE:END>>>
<<<SLATE:DONE false>>>
<<<SLATE:FINISH>>>"""
            else:
                assert n == 3 and set(ctx["files"]) == {"handlers.py", "bot.py"}
                content = """<<<SLATE:BEGIN>>>
<<<SLATE:FILE test_bot.py>>>
from bot import handle_update
assert handle_update({"message":{"text":"hello"}}) == "Echo: hello"
print("PASS_RESUMED")
<<<SLATE:END>>>
<<<SLATE:COMMAND>>>
python3 test_bot.py
<<<SLATE:END>>>
<<<SLATE:DONE true>>>
<<<SLATE:FINISH>>>"""
        else:
            raise AssertionError(scenario)
        data = json.dumps({"choices":[{"message":{"content":content},"finish_reason":reason}],
            "usage":{"prompt_tokens":250,"completion_tokens":8192 if reason=="length" else 350,
            "completion_tokens_details":{"reasoning_tokens":7900 if reason=="length" else 0}}}).encode()
        self.send_response(200);self.send_header("Content-Type","application/json")
        self.send_header("Content-Length",str(len(data)));self.end_headers();self.wfile.write(data)

server=ThreadingHTTPServer(("127.0.0.1",0),partial(Gateway,directory="assets"))
Thread(target=server.serve_forever,daemon=True).start()
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=os.getenv("CHROME") or None,args=["--no-sandbox","--disable-gpu","--disable-dev-shm-usage"])
    page=browser.new_page(viewport={"width":390,"height":820},has_touch=True,is_mobile=True)
    errors=[]
    page.on("pageerror",lambda e: errors.append(str(e)))
    page.add_init_script('''window.Slate={
      getKey(){return ""},keepKey(){return true},cancel(){},
      async ask(id,base,key,request){
        try {
          const r=await fetch("/v1/chat/completions",{method:"POST",headers:{"Content-Type":"application/json"},body:request});
          const j=await r.json(), c=j.choices[0];
          answer(id,true,c.message.content,r.status,c.finish_reason==="length"?"truncated":"",
            {prompt:j.usage.prompt_tokens,completion:j.usage.completion_tokens,reasoning:j.usage.completion_tokens_details.reasoning_tokens});
        } catch(e) {answer(id,false,String(e),0,"")}
      }
    }''')
    page.goto("http://127.0.0.1:%s/"%server.server_port)
    page.set_default_timeout(10000)
    page.evaluate('db.model="fixture-flash";db.base="https://example.test/v1";db.provider="Свой сервер";db.noKey=true;connected=true;refresh()')
    if os.getenv("FAST"):
        page.evaluate('()=>{window.execute=async(command,files)=>({code:0,output:"PASS_RESUMED",files})}')
    def start(text):
        page.fill("#question",text)
        page.click("#send")
        page.get_by_label("Лимит ответа на запрос (токены)").select_option("8192")
        page.get_by_role("button",name="Запустить",exact=True).click()
    start("Напиши небольшого бота в несколько файлов")
    page.wait_for_function("()=>!waiting && p.history.at(-1)?.who==='summary'",timeout=220000)
    assert len(requests)==3, requests
    assert page.evaluate('Object.keys(p.files).sort().join(",")==="bot.py,handlers.py,test_bot.py" && p.snapshots.length===1')
    expect(page.locator("#history .summary").last).to_contain_text("текущая версия прошла доступные проверки")
    expect(page.locator("#history .summary").last).to_contain_text("Токены ответа по данным API: 8892")
    expect(page.locator("#history").get_by_text("Сохранены только завершённые файлы",exact=False)).to_be_visible()
    # JSON truncation, no filename guessing, and zero progress are safe.
    assert page.evaluate('()=>{try{recoverFiles(\'{"message":"x","files":{"bad.py":"oops"}}\',true);return false}catch{return true}}')
    requests.clear()
    scenario="empty"
    start("Добавь ещё небольшой модуль")
    page.wait_for_function("()=>!waiting && p.history.at(-1)?.who==='summary'",timeout=10000)
    assert len(requests)==3
    assert page.evaluate('p.draft==="Добавь ещё небольшой модуль" && Object.keys(p.files).length===3')
    assert all(len(r[0]["messages"])==2 for r in requests)
    assert not errors,errors
    print("PASS: real HTTP envelope with finish_reason=length, preserved closed file, no partial write or command/delete, resumed three-file project, guest test, usage and empty-output stop")
    browser.close()
server.shutdown()
