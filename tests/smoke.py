"""Run from repository root after tools/prepare.sh. Uses a stub for paid requests only."""
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import os
from threading import Thread
from playwright.sync_api import sync_playwright, expect

server = ThreadingHTTPServer(('127.0.0.1', 0), partial(SimpleHTTPRequestHandler, directory='assets'))
Thread(target=server.serve_forever, daemon=True).start()
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=os.getenv('CHROME') or None)
    page = browser.new_page(viewport={'width': 360, 'height': 740}, has_touch=True)
    errors = []
    page.on('pageerror', lambda e: errors.append(str(e)))
    page.add_init_script('''window.Slate={
      ask(id,provider,key,request){
        window.sent=JSON.parse(request);
        answer(id,true,JSON.stringify({message:"Проверка",files:{"src/new.py":"print(21*2)"},command:"python3 src/new.py"}));
      },cancel(){}
    }''')
    page.goto('http://127.0.0.1:%s/' % server.server_port)
    click=page.click
    def button(name):
        page.get_by_role('button',name=name,exact=True).click()
    click('#model')
    page.locator('#body input').first.fill('mock')
    page.fill('input[type=password]','secret-canary')
    button('Сохранить')
    page.fill('#question','Напиши программу')
    click('#send')
    assert page.evaluate('typeof sent') == 'undefined'
    page.locator('#body .white').click()
    assert page.evaluate('!JSON.stringify(localStorage).includes("secret-canary") && !JSON.stringify(sent).includes("secret-canary")')
    assert page.evaluate('!p.files["src/new.py"]')
    button('Принять')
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
    print('PASS: approval, files, offline storage, history, validation, projects')
    if not os.getenv('FAST'):
        click('#run')
        output=page.locator('#output')
        expect(output).to_contain_text('Код выхода · 0',timeout=220000)
        expect(output).to_contain_text('Привет, Мир!')
        button('python3 test_main.py')
        expect(output).to_contain_text('Тест пройден',timeout=130000)
        expect(page.locator('#status')).to_have_text('Готов',timeout=20000)
        assert output.inner_text().count('Код выхода · 0') == 2
        page.fill('#cmd','exit 7')
        page.press('#cmd','Enter')
        expect(output).to_contain_text('Код выхода · 7',timeout=10000)
        print('PASS: guest Linux, Python, Unicode, imports, exit codes')
    assert not errors, errors
    browser.close()
server.shutdown()
