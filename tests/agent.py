"""Integration test: autonomous creation from an empty project, real guest checks and repair."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import os
from threading import Thread
from playwright.sync_api import sync_playwright, expect

server = ThreadingHTTPServer(('127.0.0.1', 0), partial(SimpleHTTPRequestHandler, directory='assets'))
Thread(target=server.serve_forever, daemon=True).start()
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv('CHROME') or None, args=['--no-sandbox','--disable-gpu','--disable-dev-shm-usage'])
    page = browser.new_page(viewport={'width': 390,'height': 820}, has_touch=True, is_mobile=True)
    errors=[]
    page.on('pageerror', lambda e: errors.append(str(e)))
    page.add_init_script('''window.requests=[]; window.scenario="build"; window.Slate={
      getKey(){return "test-canary"}, keepKey(){return true}, cancel(){window.canceled=true},
      ask(id,base,key,request){
        const ctx=JSON.parse(JSON.parse(request).messages[1].content); requests.push(ctx);
        let result;
        if(scenario==="cancel"){window.delayed=id;return}
        if(scenario==="invalid"){result={message:"bad",files:{"../escape.py":"oops"},done:true}}
        if(scenario==="loop"){result={message:"continue",files:{},command:"",done:false}}
        if(scenario==="progress"){result={message:"continue",files:{["step"+ctx.step+".py"]:"print(1)"},command:"",done:false}}
        if(scenario==="protected"){result={message:"bad",files:{"src/main.py":"overwrite"},done:true}}
        if(scenario==="delete"){result={message:"rename",files:{"src/renamed.py":ctx.files["src/main.py"]},delete:["src/main.py"],done:true}}
        if(scenario==="review"){result={message:"review",files:{"unexpected.py":"oops"},command:"exit 9",done:true}}
        if(scenario==="build"){
          if(ctx.step===1) result={message:"Создаю программу и тест",files:{"src/main.py":"def add(a,b):\\n    return a-b\\n","test_main.py":"from src.main import add\\nassert add(2, 3) == 5\\nprint('PASS_AUTO')\\n"},command:"python3 test_main.py",done:true};
          else {
            if(ctx.lastTest.code===0||!ctx.lastTest.output.includes("AssertionError")||!ctx.files["src/main.py"]) throw Error("Real failing output not sent");
            result={message:"Исправляю арифметику",files:{"src/main.py":"def add(a,b):\\n    return a+b\\n"},command:"python3 test_main.py && mkdir -p reports && echo verified > reports/check.txt",done:true};
          }
        }
        setTimeout(()=>answer(id,true,JSON.stringify(result)),scenario==="invalid"?200:20);
      }
    }''')
    page.goto('http://127.0.0.1:%s/' % server.server_port)
    page.set_default_timeout(10000)
    assert page.evaluate('Object.keys(p.files).length===0 && p.active===""')
    page.click('[data-tab=editor]')
    expect(page.locator('#emptyEditor')).to_be_visible()
    page.click('#emptyAgent')
    # Set only mock credentials; no real service contacted.
    page.evaluate('db.model="mock";db.base="https://example.test/v1";connected=true;modelLabel()')
    if os.getenv('FAST'):
        page.evaluate('''() => {window.execute=async(command, files)=> command.includes("mkdir")?{code:0,output:"PASS_AUTO",files:{...files,"reports/check.txt":"verified\\n"}}:(files["src/main.py"]?.includes("a-b")?{code:1,output:"AssertionError"}:{code:0,output:"PASS_AUTO",files});}''')
    def start(task, budget=3):
        page.click('[data-tab=chat]')
        page.fill('#question', task)
        page.click('#send')
        expect(page.get_by_text('Запустить агента?',exact=True)).to_be_visible()
        if page.get_by_label('Максимум запросов на задачу').count():
            page.get_by_label('Максимум запросов на задачу').select_option(str(budget))
        page.get_by_role('button',name='Запустить',exact=True).click()

    def finished(task, summary, timeout=10000):
        # The feed retains earlier summaries. A matching message from a previous
        # task is not evidence that the newly launched task has finished.
        page.wait_for_function(
            "task => requests.length > 0 && requests.every(r => r.task === task) && !waiting && agent === null",
            arg=task, timeout=timeout)
        expect(page.locator('#history .summary').last).to_contain_text(summary)

    start('Создай программу с тестом с нуля')
    expect(page.get_by_text('Проверка не прошла · код 1',exact=False)).to_be_visible(timeout=220000)
    finished('Создай программу с тестом с нуля', 'Задача завершена. Файлы сохранены', timeout=220000)
    assert page.evaluate('requests.length===2 && Object.keys(requests[0].files).length===0 && p.files["src/main.py"].includes("a+b") && p.files["reports/check.txt"].trim()==="verified"')
    assert page.evaluate('p.snapshots.length===1 && Object.keys(p.snapshots[0].files).length===0')
    page.click('[data-tab=editor]')
    expect(page.locator('#emptyEditor')).to_be_hidden()
    assert page.locator('#tabs button').count()==3
    # Undo the whole job with a single saved revision.
    page.click('#undo')
    page.get_by_text('До задачи агента',exact=False).click()
    page.get_by_role('button',name='Восстановить',exact=True).click()
    expect(page.locator('#emptyEditor')).to_be_visible()
    assert page.evaluate('Object.keys(p.files).length===0')
    print('PASS: empty project -> real command failure -> API repair -> success -> shell-generated file -> rollback')
    # Verify protected paths, atomic validation, max budget, cancellation, review and rename.
    page.evaluate('p.files={"src/main.py":"print(1)"};p.active="src/main.py";p.excluded=["src/main.py"];refresh();window.scenario="protected";requests.length=0;')
    start('Проверь защиту файла')
    finished('Проверь защиту файла', 'Модель вернула неприменимый ответ.')
    assert page.evaluate('p.files["src/main.py"]==="print(1)" && requests.length===1 && requests.every(r=>Object.keys(r.files).length===0)')
    page.evaluate('p.excluded=[];window.scenario="invalid";requests.length=0')
    start('Проверь путь')
    finished('Проверь путь', 'Модель вернула неприменимый ответ.')
    assert page.evaluate('!Object.hasOwn(p.files,"../escape.py") && requests.length===1')
    page.evaluate('window.scenario="loop";requests.length=0')
    start('Проверка бюджета')
    finished('Проверка бюджета', 'Несколько шагов подряд без новых файлов')
    assert page.evaluate('requests.length===3 && !waiting')
    page.evaluate('window.scenario="progress";requests.length=0;')
    start('Проверка лимита с изменениями', budget=8)
    finished('Проверка лимита с изменениями', 'Лимит шагов достигнут.')
    assert page.evaluate('requests.length===8 && !waiting')
    page.evaluate('window.scenario="cancel";requests.length=0')
    start('Отмена')
    expect(page.locator('.agentLive')).to_be_visible()
    page.get_by_role('button',name='Остановить',exact=True).click()
    page.evaluate('answer(delayed,true,JSON.stringify({message:"late",files:{"late.py":"bad"},done:true}))')
    finished('Отмена', 'Агент остановлен.')
    assert page.evaluate('!waiting && canceled && !Object.hasOwn(p.files,"late.py")')
    page.evaluate('window.scenario="review";db.role="Ревьюер";requests.length=0')
    start('Ревью')
    finished('Ревью', 'review')
    assert page.evaluate('!Object.hasOwn(p.files,"unexpected.py") && requests.length===1')
    page.evaluate('window.scenario="delete";db.role="Разработчик";requests.length=0')
    start('Переименуй файл')
    # Renaming now triggers mandatory verification in a fresh Linux guest.
    # Wait for the real command to finish (including guest boot), not only the API reply.
    finished('Переименуй файл', 'Задача завершена. Файлы сохранены', timeout=220000)
    assert page.evaluate('lastTerminalResult.code === 0'), 'Renamed project did not pass Linux verification'
    assert page.evaluate('!Object.hasOwn(p.files,"src/main.py") && p.files["src/renamed.py"]==="print(1)"')
    assert page.evaluate('!JSON.stringify(localStorage).includes("test-canary") && !JSON.stringify(requests).includes("test-canary")')
    assert not errors, errors
    print('PASS: protected paths, malformed paths, bounded retries, cancellation, reviewer, rename, no key in state')
    browser.close()
server.shutdown()
