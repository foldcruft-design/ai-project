"""Regression: omitted second command, actual Linux failure/repair, separate review models."""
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
      window.requests=[];window.netCalls=[];
      window.Slate={
        getProfileKey(id){return "fixture-"+id},getKey(){return "fixture-lead"},keepKey(){return true},cancel(){},
        fetchResource(id,url){netCalls.push(url);setTimeout(()=>networkAnswer(id,true,"public documentation"),20)},
        ask(id,base,key,req){
          const body=JSON.parse(req), ctx=JSON.parse(body.messages[1].content);
          requests.push({model:body.model,base,key,ctx});
          let result;
          if(body.model==="review-one"){
            if(!ctx.lastTest||ctx.lastTest.code!==0)throw Error("Missing test");
            return setTimeout(()=>answer(id,true,"Добавить проверку отрицательных чисел."),20);
          }
          if(body.model==="review-two"){
            if(!ctx.discussion[0]?.opinion.includes("отрицательных"))throw Error("Missing peer review");
            return setTimeout(()=>answer(id,true,"Не согласен: покрытие уже есть, но нужна проверка нуля."),20);
          }
          if(ctx.step===1)result={message:"Создаю программу и тест",files:{"main.py":"def add(a,b):\n    return a-b\n","tests/test_main.py":"import unittest\nfrom main import add\nclass Test(unittest.TestCase):\n    def test_add(self):\n        self.assertEqual(add(2,3),5)\n"},command:"python3 -m unittest discover -v -s tests",done:false};
          else if(ctx.step===2){
            if(ctx.lastTest.code!==1||!ctx.lastTest.output.includes("AssertionError"))throw Error("Actual error missing");
            // Reproduce user's screenshot: the model fixes code but omits command.
            result={message:"Исправляю код",files:{"main.py":"def add(a,b):\n    return a+b\n"},done:true};
          }else{
            if(ctx.discussion.length!==2||ctx.lastTest.code!==0)throw Error("Missing team discussion");
            result={message:"Учёл оба мнения",files:{"tests/test_main.py":ctx.files["tests/test_main.py"]+"    def test_zero(self):\n        self.assertEqual(add(0,0),0)\n    def test_negative(self):\n        self.assertEqual(add(-1,-2),-3)\n"},done:true};
          }
          setTimeout(()=>answer(id,true,JSON.stringify(result)),20);
        }
      };
    ''')
    page.goto("http://127.0.0.1:%s/"%server.server_port)
    page.set_default_timeout(10000)
    page.evaluate('''() => {
      db.connections=[{id:"lead",name:"Ведущий",model:"lead",base:"https://lead.test/v1",noKey:false},
        {id:"one",name:"Ревью A",model:"review-one",base:"https://one.test/v1",noKey:false},
        {id:"two",name:"Ревью B",model:"review-two",base:"https://two.test/v1",noKey:false}];
      db.activeConnection="lead";db.model="lead";db.base=db.connections[0].base;token="fixture-lead";connected=true;modelLabel();
    }''')
    if os.getenv("FAST"):
        page.evaluate('''()=>{window.execute=async(command,files)=>({code:files["main.py"]?.includes("a-b")?1:0,output:files["main.py"]?.includes("a-b")?"AssertionError":"OK",files})}''')
    page.fill("#question","Создай программу и проверь")
    page.click("#send")
    page.get_by_label("Максимум запросов на задачу").select_option("8")
    page.locator(".teamPick input").first.check()
    page.locator(".teamPick input").last.check()
    page.get_by_role("button",name="Запустить",exact=True).click()
    page.wait_for_function("()=>!waiting&&p.history.at(-1)?.who==='summary'",timeout=220000)
    assert page.evaluate('requests.map(x=>x.model).join(",")==="lead,lead,review-one,review-two,lead"')
    assert page.evaluate('requests.map(x=>x.key).join(",")==="fixture-lead,fixture-lead,fixture-one,fixture-two,fixture-lead"')
    assert page.evaluate('requests.every(x=>!JSON.stringify(x.ctx).includes("fixture-"))')
    expect(page.locator("#history .summary").last).to_contain_text("текущая версия прошла доступные проверки")
    expect(page.locator("#history").get_by_text("Повтор неудачной проверки",exact=False)).to_be_visible()
    assert page.evaluate('p.files["tests/test_main.py"].includes("test_zero") && p.files["main.py"].includes("a+b")')
    page.click('[data-tab=shell]')
    expect(page.locator("#terminalExit")).to_have_text("Код 0")
    assert page.evaluate('projectEntry(p.files)==="python3 \'main.py\'"')
    page.fill("#cmd","netget https://docs.python.org/3/library/unittest.html docs.txt")
    page.locator("#terminal button").click()
    expect(page.get_by_text("Разрешить HTTPS-загрузку?",exact=True)).to_be_visible()
    assert page.evaluate("netCalls.length===0")
    page.get_by_role("button",name="Загрузить",exact=True).click()
    page.wait_for_function('()=>p.files["docs.txt"]==="public documentation"')
    assert page.evaluate('netCalls.length===1')
    page.fill("#cmd","netget https://example.test/secret secret.txt")
    page.locator("#terminal button").click()
    page.wait_for_function('()=>lastTerminalResult.code===1')
    assert page.evaluate('netCalls.length===1 && !p.files["secret.txt"]')
    page.click('[data-tab=editor]')
    assert page.evaluate('document.documentElement.scrollWidth===innerWidth')
    assert not errors,errors
    print("PASS: failed unittest -> file-only repair -> automatic rerun -> two separate reviewers exchange real observations -> lead edits -> mandatory tests -> consented HTTPS mock")
    browser.close()
server.shutdown()
