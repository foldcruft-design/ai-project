"""Regression for runaway usage and per-task budgets, with synthetic provider responses."""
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
    page.add_init_script(r'''
      window.requests=[];window.scenario="huge";
      window.Slate={
        getKey(){return "synthetic-only"},keepKey(){return true},cancel(){},
        ask(id,base,key,raw){
          const body=JSON.parse(raw);
          requests.push(body);
          const ctx=JSON.parse(body.messages.at(-1).content);
          let out={message:"Продолжаю",files:{["step"+ctx.step+".py"]:"print(1)"},done:false};
          let meta={prompt:250,completion:1000,reasoning:800,total:1250};
          if(scenario==="huge")meta={prompt:3100,completion:4996900,total:5000000,reasoning:4980000};
          if(scenario==="omit")return setTimeout(()=>answer(id,false,"400",400,"omit_tokens"),20);
          if(scenario==="cumulative")meta={prompt:10000,completion:1000,total:11000,reasoning:800};
          if(scenario==="normal")out={message:"OK",files:{},done:true};
          if(scenario==="unknown")meta={};
          setTimeout(()=>answer(id,true,JSON.stringify(out),200,"",meta),20);
        }
      };
    ''')
    page.goto("http://127.0.0.1:%s/"%server.server_port)
    page.set_default_timeout(10000)
    page.evaluate('db.model="fixture";db.base="https://example.test/v1";connected=true;db.role="Разработчик";refresh();')
    page.evaluate('window.execute=async(command,files)=>({code:0,output:"OK",files})')
    def start(scenario,task="Проверь расход",context=None,budget=None):
        page.evaluate('s=>{window.scenario=s;requests.length=0;}',scenario)
        page.fill("#question",task)
        page.click("#send")
        expect(page.get_by_label("Максимум запросов на задачу")).to_have_value("3")
        expect(page.get_by_label("Лимит ответа на запрос (токены)")).to_have_value("4096")
        if context:
            page.get_by_label("Максимум отправленного контекста на задачу (КиБ)").select_option(context)
        if budget:
            page.get_by_label("Остановить после токенов по данным API").select_option(budget)
        page.get_by_role("button",name="Запустить",exact=True).click()
        page.wait_for_function("()=>!waiting&&agent===null")
    start("huge")
    assert page.evaluate("requests.length===1 && requests[0].max_tokens===4096 && Object.keys(p.files).length===0")
    expect(page.locator("#history .summary").last).to_contain_text("Защита расхода")
    expect(page.locator("#history .summary").last).to_contain_text("5000000")
    start("omit")
    assert page.evaluate("requests.length===1")
    expect(page.locator("#history .summary").last).to_contain_text("Запрос без ограничения запрещён")
    page.evaluate('db.compat={base:db.base,model:db.model,tokens:"none",compact:false}')
    start("normal")
    assert page.evaluate("requests.length===1 && requests[0].max_tokens===4096")
    expect(page.locator("#history .summary").last).to_contain_text("Всего по данным API: 1250")
    start("cumulative",budget="16000")
    assert page.evaluate("requests.length===2 && Object.keys(p.files).length===1")
    expect(page.locator("#history .summary").last).to_contain_text("22000 токенов")
    page.evaluate('p.files={"big.py":"# "+"а".repeat(40000)};p.active="big.py";refresh()')
    start("unknown",context="64")
    assert page.evaluate("requests.length===0")
    expect(page.locator("#history .summary").last).to_contain_text("Исчерпан лимит отправляемого контекста")
    page.evaluate('p.files={};p.active="";refresh()')
    start("unknown")
    assert page.evaluate("requests.length===3")
    expect(page.locator("#history .summary").last).to_contain_text("Точный расход неизвестен")
    assert not errors,errors
    print("PASS: huge provider usage stops immediately, explicit output cap survives legacy setting, no unbounded retry, cumulative usage/UTF-8 context/request limits, unknown usage visible")
    browser.close()
server.shutdown()
