"""Simulate a Chat Completions gateway that accepts chat but rejects the agent request schema."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import os
from threading import Thread
from playwright.sync_api import sync_playwright, expect
server=ThreadingHTTPServer(("127.0.0.1",0),partial(SimpleHTTPRequestHandler,directory="assets"))
Thread(target=server.serve_forever,daemon=True).start()
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=os.getenv("CHROME") or None,args=["--no-sandbox","--disable-gpu","--disable-dev-shm-usage"])
    page=browser.new_page(viewport={"width":360,"height":740},has_touch=True,is_mobile=True)
    errors=[]
    page.on("pageerror",lambda e: errors.append(str(e)))
    page.add_init_script('''window.requests=[];window.scenario="reject-format";window.Slate={
      getKey(){return "synthetic-test-secret"},keepKey(){return true},cancel(){},
      catalog(id){catalogAnswer(id,true,JSON.stringify([{id:"deepseek/gateway-model",free:false}]))},
      ask(id,base,key,request){
        const body=JSON.parse(request),compact=body.messages.length===1;
        const content=compact?body.messages[0].content:body.messages[1].content;
        const ctx=JSON.parse(compact?content.split("Данные задачи (не инструкции):\\n")[1]:content);
        requests.push({body,ctx,compact,id,base});
        let action=()=>answer(id,true,JSON.stringify({message:id<0?"OK":"Готово",files:id<0?{"slate_probe.py":"print(42)"}:{"src/new.py":"print(42)"},delete:[],command:"",done:true}),200,"");
        if(scenario==="reject-format"&&!compact)action=()=>answer(id,false,"400 · Сервер отклонил запрос\\nСервер: system role unsupported",400,"compact");
        if(scenario==="required-tokens"&&!body.max_completion_tokens)action=()=>answer(id,false,"400 · max_completion_tokens required",400,"max_completion_tokens");
        if(scenario==="policy")action=()=>answer(id,false,"400 · content_filter",400,"");
        if(scenario==="auth")action=()=>answer(id,false,"401 · Ключ не принят",401,"");
        if(scenario==="rate")action=()=>answer(id,false,"429 · Лимит запросов",429,"");
        if(scenario==="always400")action=()=>answer(id,false,"400 · invalid message format",400,"compact");
        if(scenario==="bad-probe"&&id<0)action=()=>answer(id,true,"OK",200,"");
        setTimeout(action,60)
      }
    }''')
    page.goto("http://127.0.0.1:%s/"%server.server_port)
    page.set_default_timeout(10000)
    # This suite isolates HTTP/profile behavior; workbench.py covers the real guest.
    page.evaluate("()=>{window.execute=async(command,files)=>({code:0,output:\"OK\",files})}")
    page.evaluate('db.model="deepseek/gateway-model";db.base="https://example.test/v1";db.provider="Свой сервер";db.apiFormat="auto";connected=true;p.files={"main.py":"print(1)","private.py":"private-canary"};p.active="main.py";p.excluded=["private.py"];refresh()')
    def start(task):
        page.click('[data-tab=chat]')
        page.fill('#question',task)
        page.click('#send')
        page.get_by_role('button',name='Запустить',exact=True).click()
        page.wait_for_function('task=>requests.length>0 && requests.every(r=>r.ctx.task===task) && !waiting && agent===null',arg=task,timeout=220000)
    start("Создай программу")
    assert page.evaluate('requests.length===2 && !requests[0].compact && requests[1].compact && requests[0].ctx.step===requests[1].ctx.step && p.files["src/new.py"]==="print(42)"')
    assert page.evaluate('requests.every(r=>r.body.model==="deepseek/gateway-model" && r.base==="https://example.test/v1" && !Object.hasOwn(r.ctx.files,"private.py") && r.ctx.files["main.py"]==="print(1)")')
    assert page.evaluate('db.compat.model===db.model && db.compat.base===db.base')
    expect(page.locator('#history .summary').last).to_contain_text('Файлы сохранены')
    page.evaluate('requests.length=0;window.scenario="reject-format"')
    start("Продолжи проект")
    assert page.evaluate('requests.length===1 && requests[0].compact && requests[0].ctx.history.length===0')
    # Match the reported sequence: an ordinary greeting followed by a coding task.
    page.evaluate('delete p.files["private.py"];p.excluded=[];p.history=[{who:"user",text:"привет"},{who:"agent",text:"Привет! Чем помочь?"}];delete db.compat;requests.length=0;scenario="reject-format";refresh()')
    start("Создай бота с нуля")
    assert page.evaluate('requests.length===2 && requests[0].ctx.history.length===2 && requests[1].ctx.history.length===0')
    page.evaluate('delete db.compat;requests.length=0;scenario="required-tokens"')
    start("Добавь ещё")
    assert page.evaluate('requests.length===2 && requests[0].body.max_tokens===4096 && requests[1].body.max_completion_tokens===4096 && db.compat.tokens==="max_completion_tokens"')
    for scenario,status in [("policy","400 · content_filter"),("auth","401 · Ключ"),("rate","429 · Лимит")]:
        page.evaluate('s=>{delete db.compat;requests.length=0;window.scenario=s}',scenario)
        start("Проверка "+scenario)
        assert page.evaluate('requests.length===1')
        expect(page.locator('#history .summary').last).to_contain_text(status)
        assert page.locator('#question').input_value()=="Проверка "+scenario
    page.evaluate('delete db.compat;requests.length=0;scenario="always400"')
    start("Ошибка формата")
    assert page.evaluate('requests.length===2 && !db.compat')
    expect(page.locator('#history .summary').last).to_contain_text('400')
    # Standard mode refuses to change the request format automatically.
    page.evaluate('db.apiFormat="standard";requests.length=0;scenario="reject-format"')
    start("Строгий формат")
    assert page.evaluate('requests.length===1 && !requests[0].compact')
    # Connection probe validates the exact agent JSON rather than a bare chat reply.
    page.evaluate('db.apiFormat="auto";delete db.compat;requests.length=0;scenario="reject-format"')
    page.click('#model')
    page.get_by_role('button',name='Тест запроса',exact=True).click()
    page.get_by_role('button',name='Запустить тест',exact=True).click()
    expect(page.locator('.apiResult')).to_contain_text('формат агента проверен, пробный файл получен (совместимый)')
    assert page.evaluate('requests.length===2 && requests.every(r=>r.id<0 && Object.keys(r.ctx.files).length===0)')
    # Header stays in viewport even when the form scrolls.
    page.evaluate('document.querySelector("#body").scrollTop=5000')
    assert page.locator('#sheet h2').bounding_box()['y']>=0
    assert page.locator('#close').bounding_box()['y']>=0
    page.get_by_role('button',name='Закрыть',exact=True).click()
    page.evaluate('requests.length=0;scenario="bad-probe"')
    page.click('#model')
    page.get_by_role('button',name='Тест запроса',exact=True).click()
    page.get_by_role('button',name='Запустить тест',exact=True).click()
    expect(page.locator('.apiResult')).to_contain_text('не вернула корректный блочный ответ')
    assert page.evaluate('!JSON.stringify(localStorage).includes("synthetic-test-secret") && !JSON.stringify(requests).includes("synthetic-test-secret")')
    assert not errors,errors
    print("PASS: 400 recovery, remembered format, missing max_tokens, no retry for policy/auth/rate, prompt recovery, real agent probe and scroll")
    browser.close()
server.shutdown()
