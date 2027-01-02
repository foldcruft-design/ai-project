"""Run from repository root after tools/prepare.sh. Uses a stub for paid requests only."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import os
from threading import Thread
from playwright.sync_api import sync_playwright, expect

server = ThreadingHTTPServer(('127.0.0.1', 0), partial(SimpleHTTPRequestHandler, directory='assets'))
Thread(target=server.serve_forever, daemon=True).start()
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv('CHROME') or None,args=['--disable-gpu','--disable-dev-shm-usage'])
    page = browser.new_page(viewport={'width': 360, 'height': 740}, has_touch=True, is_mobile=True)
    errors = []
    page.on('pageerror', lambda e: errors.append(str(e)))
    page.add_init_script('''window.Slate={
      catalog(id,base,key){
        window.catalogBase=base; catalogAnswer(id,true,JSON.stringify([{id:"qwen-test",free:true},{id:"paid-test",free:false}]));
      },
      keepKey(){return true},getKey(){return ''},
      ask(id,provider,key,request){
        window.apiBase=provider;
        if(id<0){answer(id,true,JSON.stringify({message:"OK",files:{"slate_probe.py":"print(42)"},delete:[],command:"",done:true}));return}
        window.sent=JSON.parse(request);
        answer(id,true,JSON.stringify({message:"Проверка",files:{"src/new.py":"print(21*2)"},command:"",done:true}));
      },cancel(){}
    }''')
    page.goto('http://127.0.0.1:%s/' % server.server_port)
    click=page.click
    def button(name):
        page.get_by_role('button',name=name,exact=True).click()
    page.set_default_timeout(10000)
    page.evaluate('db.list[0]=project("Первый проект","Python");switchTo(0)')
    click('#scope')
    page.locator('#body input').last.uncheck()
    button('Готово')
    click('#model')
    page.get_by_label('Провайдер').select_option('Свой сервер')
    page.get_by_label('Base URL').fill('https://example.test/api/v1/chat/completions')
    page.fill('input[type=password]','secret-\ncanary')
    button('Загрузить модели')
    assert page.evaluate('catalogBase === "https://example.test/api/v1"')
    page.get_by_label('Только бесплатные по данным API').check()
    expect(page.get_by_text('paid-test',exact=True)).to_have_count(0)
    page.get_by_text('qwen-test',exact=True).click()
    button('Тест запроса')
    button('Запустить тест')
    expect(page.locator('.apiResult')).to_contain_text('Модель отвечает: OK')
    assert page.evaluate('normalizeBase("https://example.test/v1/models") === "https://example.test/v1"')
    button('Сохранить')
    page.fill('#question','Напиши программу')
    click('#send')
    assert page.evaluate('typeof sent') == 'undefined'
    page.locator('#body .white').click()
    assert page.evaluate('!JSON.stringify(localStorage).includes("secret-canary") && !JSON.stringify(sent).includes("secret-canary")')
    assert page.evaluate('p.files["src/new.py"] === "print(21*2)"')
    assert page.evaluate('Object.keys(JSON.parse(sent.messages[1].content).files).join() === "main.py"')
    assert page.evaluate('apiBase === "https://example.test/api/v1"')
    page.wait_for_function("()=>!waiting",timeout=220000)
    click('[data-tab=editor]')
    click('#tabs button:last-child')
    expect(page.locator('#code')).to_have_value('print(21*2)')
    page.reload()
    click('[data-tab=editor]')
    expect(page.locator('#code')).to_have_value('print(21*2)')
    click('#undo')
    page.locator('#body .item').last.click()
    button('Восстановить')
    assert page.evaluate('!p.files["src/new.py"]')
    assert page.evaluate('["../x", "/x", "x;pwd", "__proto__", "a//b"].every(x=>!valid(x))')
    click('#addProject')
    page.fill('#body input','Test')
    page.select_option('select',label='Shell')
    button('Создать')
    assert page.evaluate('p.active==="main.sh"')
    click('#projects')
    button('Первый проект')
    click('[data-tab=editor]')
    assert page.evaluate('document.documentElement.scrollWidth===innerWidth')
    for width,height in [(320,640),(360,740),(412,840)]:
        page.set_viewport_size(dict(width=width,height=height))
        page.wait_for_timeout(120)
        assert page.evaluate('document.documentElement.scrollWidth===innerWidth')
        assert page.evaluate('document.querySelector("#keys").scrollWidth<=innerWidth')
        assert page.locator('nav').bounding_box()['y']+page.locator('nav').bounding_box()['height']<=height+1
    click('#tabs button:last-child')
    assert page.evaluate('cm.getValue().includes("Тест пройден")')
    click('#tabs button:first-child')
    click('#find')
    page.fill('#needle','greet')
    click('#next')
    assert page.evaluate('cm.getSelection()==="greet"')
    click('#endFind')
    page.evaluate('cm.focus()')
    page.set_viewport_size(dict(width=412,height=420))
    expect(page.locator('nav')).to_be_hidden()
    keys=page.locator('#keys').bounding_box()
    assert keys and keys['y']+keys['height']<=421
    page.evaluate('cm.setCursor(0,0)')
    button('()')
    assert page.evaluate('cm.getValue().startsWith("()")')
    button('Отменить')
    assert page.evaluate('cm.getValue().startsWith("def")')
    page.set_viewport_size(dict(width=412,height=840))
    expect(page.locator('nav')).to_be_visible()
    print('PASS: narrow screens, keyboard, tabs, search, undo')
    print('PASS: auto-save, scope, files, offline storage, history, validation, projects')
    if not os.getenv('FAST'):
        click('#run')
        output=page.locator('#output')
        expect(output).to_contain_text('Код выхода · 0',timeout=220000)
        expect(output).to_contain_text('Привет, Мир!')
        button('Команды')
        button('python3 test_main.py')
        expect(output).to_contain_text('Тест пройден',timeout=130000)
        expect(page.locator('#status')).to_have_text('Готов',timeout=20000)
        assert output.inner_text().count('Код выхода · 0') == 2
        page.fill('#cmd', '''qjs -e 'console.log(21*2)'; lua5.4 -e 'print(3*5)'; sqlite3 :memory: 'select 7+4;' ''')
        page.press('#cmd','Enter')
        expect(output).to_contain_text('42\n15\n11',timeout=40000)
        expect(page.locator('#status')).to_have_text('Готов')
        page.fill('#cmd', 'pkg install python; node --version; git --version')
        page.press('#cmd','Enter')
        expect(output).to_contain_text('уже установлен',timeout=20000)
        expect(output).to_contain_text('git version',timeout=40000)
        expect(page.locator('#status')).to_have_text('Готов')
        page.fill('#cmd', 'mkdir -p src; cd src; echo hello > note.txt')
        page.press('#cmd','Enter')
        expect(page.locator('#sync')).to_be_enabled(timeout=40000)
        page.fill('#cmd', 'cat note.txt')
        page.press('#cmd','Enter')
        expect(output).to_contain_text('hello',timeout=20000)
        expect(page.locator('#status')).to_have_text('Готов')
        page.click('#sync')
        button('Применить')
        assert page.evaluate('p.files["src/note.txt"].trim()==="hello"')
        click('[data-tab=shell]')
        page.fill('#cmd','exit 7')
        page.press('#cmd','Enter')
        expect(output).to_contain_text('Код выхода · 7',timeout=190000)
        print('PASS: guest Linux, Python, Unicode, imports, exit codes')
    assert not errors, errors
    browser.close()
server.shutdown()
