"""Profile vault isolation, migration, balance stop, alternative response protocol."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import os
from threading import Thread
from playwright.sync_api import sync_playwright, expect
server=ThreadingHTTPServer(("127.0.0.1",0),partial(SimpleHTTPRequestHandler,directory="assets"))
Thread(target=server.serve_forever,daemon=True).start()
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=os.getenv("CHROME") or None,args=["--no-sandbox","--disable-gpu","--disable-dev-shm-usage"])
    page=browser.new_page(viewport={"width":390,"height":820},has_touch=True,is_mobile=True)
    errors=[]
    page.on("pageerror",lambda e: errors.append(str(e)))
    page.add_init_script(r'''
      if (!sessionStorage.getItem("setup")) {
        sessionStorage.setItem("setup","1");
        localStorage.setItem("slate",JSON.stringify({
          list:[{name:"Миграция",files:{},active:"",history:[],snapshots:[],draft:""}],current:0,
          base:"https://example.test/v1",provider:"Свой сервер",model:"old-model",noKey:false
        }));
        sessionStorage.setItem("native-legacy","fixture-old");
      }
      window.requests=[];window.scenario="billing";
      window.Slate={
        getKey(){return sessionStorage.getItem("native-legacy")||""},
        keepKey(b,k,keep){if(!keep)sessionStorage.removeItem("native-legacy");return true},
        getProfileKey(id,b){return sessionStorage.getItem("native:"+id+"|"+b)||""},
        keepProfileKey(id,b,k,keep){const slot="native:"+id+"|"+b;if(keep)sessionStorage.setItem(slot,k);else sessionStorage.removeItem(slot);return true},
        catalog(id,b,k){setTimeout(()=>catalogAnswer(id,true,JSON.stringify([{id:"qwen-coder",free:false},{id:"mistral-coder",free:false}])),10)},
        cancel(){},
        ask(id,b,k,request){
          const body=JSON.parse(request),blocks=body.messages[0].content.includes("<<<SLATE:BEGIN>>>");
          requests.push({id,b,k,body,blocks});
          let status=200,hint="",ok=true,reply="";
          if(scenario==="billing"){status=402;ok=false;reply="402 · Недостаточно баланса";}
          if(scenario==="greeting")reply="Привет! Чем помочь?";
          if(scenario==="broken")reply=blocks?"<<<SLATE:BEGIN>>>\n<<<SLATE:MESSAGE>>>\nСоздал файл\n<<<SLATE:END>>>\n<<<SLATE:FILE src/main.py>>>\nprint(42)\n<<<SLATE:END>>>\n<<<SLATE:DONE true>>>\n<<<SLATE:FINISH>>>":"{\"message\":\"неполный";
          if(scenario==="truncated"){hint="truncated";reply='{"message":"ok","files":{"unexpected.py":"oops"},"done":true}'}
          if(scenario==="invalid-block")reply="<<<SLATE:BEGIN>>>\n<<<SLATE:MESSAGE>>>\nhello\n<<<SLATE:END>>>\n<<<SLATE:FILE ../bad.py>>>\nprint(1)\n<<<SLATE:END>>>\n<<<SLATE:DONE true>>>\n<<<SLATE:FINISH>>>";
          setTimeout(()=>answer(id,ok,reply,status,hint),25)
        }
      };
    ''')
    page.goto("http://127.0.0.1:%s/"%server.server_port)
    page.set_default_timeout(10000)
    # This suite isolates HTTP/profile behavior; workbench.py covers the real guest.
    page.evaluate("()=>{window.execute=async(command,files)=>({code:0,output:\"OK\",files})}")
    assert page.evaluate('db.connections.length===1 && token==="fixture-old" && !sessionStorage.getItem("native-legacy")')
    old_id=page.evaluate("db.activeConnection")
    page.click("#model")
    page.get_by_role("button",name="Добавить подключение",exact=True).click()
    page.get_by_label("Название подключения").fill("Второй ключ")
    page.get_by_label("Base URL").fill("https://example.test/v1")
    page.locator("#apiKey").fill("fixture-second")
    page.locator("#apiModel").fill("new-model")
    page.get_by_role("button",name="Сохранить",exact=True).click()
    assert page.evaluate('db.connections.length===2 && token==="fixture-second" && requests.length===0')
    page.reload()
    page.evaluate("()=>{window.execute=async(command,files)=>({code:0,output:\"OK\",files})}")
    assert page.evaluate('db.connections.length===2 && token==="fixture-second"')
    def job(task, scenario):
        page.evaluate('s=>{window.scenario=s;requests.length=0}',scenario)
        page.fill("#question",task)
        page.click("#send")
        page.get_by_role("button",name="Запустить",exact=True).click()
        page.wait_for_function("()=>!waiting && requests.length>0",timeout=220000)
    job("Создай новый проект","billing")
    assert page.evaluate('requests.length===1 && requests[0].k==="fixture-second" && p.draft==="Создай новый проект"')
    expect(page.locator("#history .summary").last).to_contain_text("402")
    page.click("#model")
    page.get_by_label("Сохранённые подключения").select_option(old_id)
    assert page.locator("#apiKey").input_value()=="fixture-old"
    page.get_by_role("button",name="Использовать сохранённое",exact=True).click()
    assert page.evaluate('token==="fixture-old" && requests.length===1')
    job("привет","greeting")
    assert page.evaluate('requests.length===1 && p.files && Object.keys(p.files).length===0')
    job("Создай программу","broken")
    assert page.evaluate(r'requests.length===1 && requests[0].blocks && p.files["src/main.py"]==="print(42)\n"')
    job("Продолжи","truncated")
    assert page.evaluate('requests.length===3 && !Object.hasOwn(p.files,"unexpected.py") && p.draft==="Продолжи"')
    job("Проверь защиту","invalid-block")
    assert page.evaluate('requests.length===3 && !Object.hasOwn(p.files,"../bad.py")')
    assert page.evaluate('!localStorage.getItem("slate").includes("fixture-")')
    assert not errors,errors
    print("PASS: profile migration, same-host key isolation, manual switch, 402 stop, plain chat, block fallback, partial and unsafe output rejected")
    browser.close()
server.shutdown()
