#!/usr/bin/env python3
"""Browser end-to-end check for mosaicboard (optional; requires Playwright + Chromium).

Starts the local static server, opens the sample apps in headless Chromium,
verifies behavior and writes screenshots to docs/screenshots/.

Environment variables:
  NODE_BIN           node executable (default: node)
  CHROME_EXECUTABLE  Chromium executable path (default: Playwright's bundled Chromium)
  PORT               local port (default: 8137)
  LD_LIBRARY_PATH    may be needed on minimal Linux systems for Chromium's shared libs
  SKIP_PUBLIC_HTTP   set to 1 to skip the real public time API request
"""

import json
import os
import re
import subprocess
import sys
import time
import urllib.request

from playwright.sync_api import sync_playwright

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
SHOTS = os.path.join(REPO, 'docs', 'screenshots')
PORT = int(os.environ.get('PORT', '8137'))
BASE = f'http://127.0.0.1:{PORT}'
NODE_BIN = os.environ.get('NODE_BIN', 'node')
CHROME_EXECUTABLE = os.environ.get('CHROME_EXECUTABLE') or None
SKIP_PUBLIC_HTTP = os.environ.get('SKIP_PUBLIC_HTTP') == '1'


def wait_server():
    for _ in range(50):
        try:
            with urllib.request.urlopen(BASE + '/web/', timeout=1) as r:
                if r.status == 200:
                    return
        except Exception:
            time.sleep(0.2)
    raise RuntimeError('server did not start')


def wait_title(page, title, timeout=5000):
    page.wait_for_function(
        "(t) => document.querySelector('.app-root > .mb-window .mb-window-title')?.textContent === t",
        arg=title,
        timeout=timeout,
    )


def assert_fullscreen(page, label):
    rect = page.evaluate(
        """() => {
            const el = document.querySelector('.app-root > .mb-window');
            if (!el) return null;
            const r = el.getBoundingClientRect();
            return { x: r.x, y: r.y, width: r.width, height: r.height,
                     vw: window.innerWidth, vh: window.innerHeight };
        }"""
    )
    assert rect is not None, f'{label}: window not found'
    assert rect['x'] == 0 and rect['y'] == 0, (label, rect)
    assert abs(rect['width'] - rect['vw']) <= 1 and abs(rect['height'] - rect['vh']) <= 1, (label, rect)


def assert_no_dialog(page):
    assert page.locator('.mb-dialog').count() == 0, 'dialog should be closed'


def main():
    os.makedirs(SHOTS, exist_ok=True)
    server = subprocess.Popen(
        [NODE_BIN, 'tools/serve.mjs', str(PORT)],
        cwd=REPO, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
    )
    results = {}
    console_errors = []
    page_errors = []
    native_dialogs = []
    try:
        wait_server()
        with sync_playwright() as p:
            launch_kwargs = {'headless': True}
            if CHROME_EXECUTABLE:
                launch_kwargs['executable_path'] = CHROME_EXECUTABLE
            browser = p.chromium.launch(**launch_kwargs)
            page = browser.new_page(viewport={'width': 960, 'height': 720})
            page.on('console', lambda m: console_errors.append(f'{m.type}: {m.text}') if m.type == 'error' else None)
            page.on('pageerror', lambda e: page_errors.append(str(e)))
            page.on('dialog', lambda d: (native_dialogs.append(d.message), d.dismiss()))

            # --- Launcher + Counter + fullscreen window ---
            page.goto(BASE + '/web/?app=../examples/counter/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            assert page.locator('.mb-window-title').inner_text() == 'Counter'
            assert_fullscreen(page, 'counter')

            page.locator('.launcher-toggle').click()
            assert page.locator('.demo-links').is_visible()
            link_texts = page.locator('.demo-links a').all_inner_texts()
            for expected in ['Counter', 'Components', 'Navigation & embed', 'Alert dialog', 'HTTP time', 'Showcase']:
                assert expected in link_texts, (expected, link_texts)
            assert page.locator('.demo-links a[aria-current="page"]').inner_text() == 'Counter'
            page.keyboard.press('Escape')
            assert not page.locator('.demo-links').is_visible()

            count = page.locator('[data-mb-id="count"]')
            assert count.inner_text() == '0'
            page.evaluate(
                "window.__countEl = document.querySelector('[data-mb-id=\\\"count\\\"]');"
                "window.__plusEl = document.querySelector('[data-mb-id=\\\"plus\\\"]');"
            )
            page.locator('[data-mb-id="plus"]').click()
            page.locator('[data-mb-id="plus"]').click()
            assert count.inner_text() == '2', count.inner_text()
            page.locator('[data-mb-id="minus"]').click()
            assert count.inner_text() == '1', count.inner_text()
            same_count = page.evaluate("document.querySelector('[data-mb-id=\\\"count\\\"]') === window.__countEl")
            same_plus = page.evaluate("document.querySelector('[data-mb-id=\\\"plus\\\"]') === window.__plusEl")
            assert same_count and same_plus, 'DOM nodes were replaced on state update (full rebuild?)'
            page.locator('[data-mb-id="username"]').fill('Bob')
            page.locator('[data-mb-id="greet"]').click()
            assert page.locator('[data-mb-id="greeting"]').inner_text() == 'Hello, Bob!'
            results['counter'] = {
                'count': count.inner_text(),
                'greeting': page.locator('[data-mb-id="greeting"]').inner_text(),
                'dom_preserved': True,
                'fullscreen': True,
                'launcher_links': len(link_texts),
            }
            page.screenshot(path=os.path.join(SHOTS, 'counter.png'))

            # --- Showcase (show/hide, custom alert dialog, navigation) ---
            page.goto(BASE + '/web/?app=../examples/showcase/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            assert page.locator('.mb-window-title').inner_text() == 'Showcase'
            assert_fullscreen(page, 'showcase')
            details = page.locator('[data-mb-id="details"]')
            assert details.is_visible()
            page.locator('[data-mb-id="toggle"]').click()
            assert not details.is_visible(), 'details should be hidden'
            assert page.locator('[data-mb-id="message"]').inner_text() == 'Details hidden'
            assert details.evaluate('el => el.hidden') is True
            page.locator('[data-mb-id="toggle"]').click()
            assert details.is_visible()
            assert page.locator('[data-mb-id="message"]').inner_text() == 'Details shown'
            logo_ok = page.evaluate(
                "(() => { const img = document.querySelector('[data-mb-component=\\\"image\\\"]');"
                " return !!img && img.complete && img.naturalWidth > 0; })()"
            )
            assert logo_ok, 'logo image did not load'
            page.locator('[data-mb-id="note"]').fill('hello')

            # UI.alert → in-app modal dialog (never window.alert()).
            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            assert page.locator('.mb-dialog-message').inner_text() == 'Note: hello'
            assert page.locator('.mb-dialog-title').inner_text() == 'Showcase'
            assert page.locator('.mb-dialog').get_attribute('role') == 'alertdialog'
            assert native_dialogs == [], f'browser alert() was used: {native_dialogs}'
            page.wait_for_timeout(250)  # let the dialog enter animation finish
            page.screenshot(path=os.path.join(SHOTS, 'showcase-dialog.png'))
            page.keyboard.press('Enter')
            page.wait_for_selector('.mb-dialog', state='detached')
            assert_no_dialog(page)

            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            page.locator('[data-mb-dialog-ok]').click()
            page.wait_for_selector('.mb-dialog', state='detached')
            assert_no_dialog(page)

            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-dialog', state='detached')
            assert_no_dialog(page)
            assert native_dialogs == []
            page.screenshot(path=os.path.join(SHOTS, 'showcase.png'))

            page.locator('[data-mb-id="openSettings"]').click()
            wait_title(page, 'Settings')
            assert page.locator('[data-mb-id="details"]').count() == 0
            assert page.locator('[data-mb-id="note2"]').input_value() == 'hello'
            assert page.locator('[data-mb-id="messages"]').inner_text() == 'Details shown'
            page.locator('[data-mb-id="bump"]').click()
            page.locator('[data-mb-id="bump"]').click()
            visits_text = page.locator('[data-mb-component="text"]', has_text='2').first.inner_text()
            assert visits_text == '2', visits_text
            page.locator('[data-mb-id="readNote"]').click()
            assert page.locator('[data-mb-id="messages"]').inner_text() == 'Note is: hello'
            page.screenshot(path=os.path.join(SHOTS, 'showcase-settings.png'))
            page.locator('[data-mb-id="back"]').click()
            wait_title(page, 'Showcase')
            assert page.locator('[data-mb-id="note"]').input_value() == 'hello'
            assert page.locator('[data-mb-id="message"]').inner_text() == 'Note is: hello'
            results['showcase'] = {
                'show_hide': True, 'custom_dialog': True, 'dialog_closed_with': ['Enter', 'OK button', 'Escape'],
                'native_dialogs': native_dialogs, 'navigation': True,
                'state_persisted': True, 'logo_loaded': logo_ok,
            }

            # --- Components showcase ---
            page.goto(BASE + '/web/?app=../examples/components/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Components')
            assert_fullscreen(page, 'components')
            tags = set(page.evaluate(
                "() => [...document.querySelectorAll('[data-mb-component]')].map(e => e.getAttribute('data-mb-component'))"
            ))
            for required in ['window', 'scroll', 'column', 'row', 'card', 'grid', 'frame', 'divider',
                             'text', 'button', 'chip', 'badge', 'input', 'textarea', 'checkbox', 'switch',
                             'radio-group', 'radio', 'slider', 'select', 'option', 'progress', 'space']:
                assert required in tags, f'missing component <{required}> (have: {sorted(tags)})'

            # Inputs + on-change handlers
            page.locator('[data-mb-id="name"]').fill('Ada')
            page.locator('[data-mb-id="name"]').press('Tab')
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\"nameEcho\"]').textContent === 'Name: Ada'"
            )
            page.locator('[data-mb-id="bio"]').fill('line one\nline two')
            page.evaluate("document.querySelector('[data-mb-id=\"bio\"]').blur()")
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\"bioEcho\"]').textContent.includes('line one')"
            )
            page.locator('[data-mb-id="sayHello"]').click()
            assert page.locator('[data-mb-id="greeting"]').inner_text() == 'Hello, Ada!'

            # Chip + badge
            page.locator('[data-mb-id="chip"]').click()
            page.locator('[data-mb-id="chip"]').click()
            assert page.locator('[data-mb-id="badge"]').inner_text() == '2'
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Chip clicked 2 time(s)'

            # Checkbox / switch / radio / select
            page.locator('[data-mb-id="agree"] input').check()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Agree changed to true'
            assert page.locator('[data-mb-id="selectionSummary"]').inner_text() == 'Selection: agree=true, notify=false'
            page.locator('[data-mb-id="notifySwitch"] input').check()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Notify changed to true'
            assert page.locator('[data-mb-id="selectionSummary"]').inner_text() == 'Selection: agree=true, notify=true'
            page.locator('[data-mb-id="size"] input[value="M"]').check()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Size: M'
            page.locator('[data-mb-id="fruit"]').select_option('cherry')
            assert page.locator('[data-mb-id="fruitEcho"]').inner_text() == 'Fruit: cherry'
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Fruit: cherry'

            # Slider (input + change events drive state and on-change)
            page.evaluate(
                """() => {
                    const el = document.querySelector('[data-mb-id="volume"]');
                    el.value = '70';
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                }"""
            )
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\"volumeText\"]').textContent === 'Volume: 70'"
            )
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Volume: 70'

            # Progress (determinate + indeterminate spinner)
            page.locator('[data-mb-id="advanceProgress"]').click()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Progress: 25'
            bar_width = page.evaluate(
                "document.querySelector('[data-mb-id=\"upload\"] .mb-progress-bar').style.width"
            )
            assert bar_width == '25%', bar_width
            spinner_ok = page.evaluate(
                "(() => { const el = document.querySelector('[data-mb-id=\"spinner\"]');"
                " return el.classList.contains('mb-progress-indeterminate') && !!el.querySelector('.mb-progress-spinner'); })()"
            )
            assert spinner_ok

            # show/hide extra panel, grid, frame, scroll, divider
            extra = page.locator('[data-mb-id="extra"]')
            assert extra.is_visible()
            page.locator('[data-mb-id="toggleExtra"]').click()
            assert not extra.is_visible()
            page.locator('[data-mb-id="toggleExtra"]').click()
            assert extra.is_visible()

            page.locator('[data-mb-id="cell5"]').click()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Grid cell 5 clicked'
            layout_ok = page.evaluate(
                """() => {
                    const grid = document.querySelector('[data-mb-id="gridDemo"]');
                    const frame = document.querySelector('[data-mb-id="frameDemo"]');
                    const scroll = document.querySelector('[data-mb-id="scrollDemo"]');
                    const divider = document.querySelector('[data-mb-component="divider"]');
                    return {
                        gridCols: getComputedStyle(grid).gridTemplateColumns.split(' ').length,
                        frameChildren: frame.children.length,
                        scrollOverflow: getComputedStyle(scroll).overflowY,
                        scrollScrollable: scroll.scrollHeight > scroll.clientHeight,
                        dividerHeight: divider.getBoundingClientRect().height,
                    };
                }"""
            )
            assert layout_ok['gridCols'] == 3, layout_ok
            assert layout_ok['frameChildren'] == 2, layout_ok
            assert layout_ok['scrollOverflow'] == 'auto' and layout_ok['scrollScrollable'], layout_ok
            assert 0 < layout_ok['dividerHeight'] <= 2, layout_ok

            page.evaluate("document.querySelector('.mb-window-content').scrollTop = 0")
            page.screenshot(path=os.path.join(SHOTS, 'components.png'))
            page.evaluate("document.querySelector('[data-mb-id=\"agree\"]').scrollIntoView({block: 'center'})")
            page.screenshot(path=os.path.join(SHOTS, 'components-controls.png'))
            results['components'] = {
                'tags': sorted(tags),
                'name_echo': page.locator('[data-mb-id="nameEcho"]').inner_text(),
                'checkbox': page.locator('[data-mb-id="selectionSummary"]').inner_text(),
                'slider': page.locator('[data-mb-id="volumeText"]').inner_text(),
                'select': page.locator('[data-mb-id="fruitEcho"]').inner_text(),
                'progress_width': bar_width,
                'grid_columns': layout_ok['gridCols'],
                'scrollable': layout_ok['scrollScrollable'],
            }

            # --- Alert dialog example (custom modal, queued alerts) ---
            page.goto(BASE + '/web/?app=../examples/dialog/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Alert Dialog')
            assert page.locator('[data-mb-id="message"]').input_value() == 'Hello from mosaicboard'
            page.locator('[data-mb-id="showAlert"]').click()
            page.wait_for_selector('.mb-dialog')
            assert page.locator('.mb-dialog-title').inner_text() == 'Alert Dialog'
            assert page.locator('.mb-dialog-message').inner_text() == 'Hello from mosaicboard'
            assert native_dialogs == [], f'browser alert() was used: {native_dialogs}'
            page.wait_for_timeout(250)  # let the dialog enter animation finish
            page.screenshot(path=os.path.join(SHOTS, 'dialog.png'))
            page.locator('[data-mb-dialog-ok]').click()
            page.wait_for_selector('.mb-dialog', state='detached')

            page.locator('[data-mb-id="showQueued"]').click()
            page.wait_for_selector('.mb-dialog')
            assert page.locator('.mb-dialog-message').inner_text() == 'First alert'
            page.keyboard.press('Enter')
            page.wait_for_function(
                "document.querySelector('.mb-dialog-message')?.textContent === 'Second alert'"
            )
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-dialog', state='detached')
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Two alerts queued'
            results['dialog'] = {'native_dialogs': native_dialogs, 'queued': ['First alert', 'Second alert']}

            # --- Navigation + embed example ---
            page.goto(BASE + '/web/?app=../examples/navigation/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Navigation')
            assert_fullscreen(page, 'navigation')
            embedded_ok = page.evaluate(
                """() => {
                    const embed = document.querySelector('[data-mb-id="widgetEmbed"]');
                    const win = embed && embed.querySelector('.mb-window');
                    return { windows: document.querySelectorAll('.mb-window').length,
                             embedTitle: win ? win.querySelector('.mb-window-title').textContent : null };
                }"""
            )
            assert embedded_ok['windows'] == 2, embedded_ok
            assert embedded_ok['embedTitle'] == 'Embedded widget', embedded_ok

            page.locator('[data-mb-id="widgetInc"]').click()
            page.locator('[data-mb-id="widgetInc"]').click()
            assert page.locator('[data-mb-id="widgetCount"]').inner_text() == '2'
            assert page.locator('[data-mb-id="mainWidgetCount"]').inner_text() == '2'

            page.locator('[data-mb-id="widgetNote"]').fill('shared note')
            assert page.locator('[data-mb-id="mainNote"]').input_value() == 'shared note'
            page.locator('[data-mb-id="mainNote"]').fill('from main')
            assert page.locator('[data-mb-id="widgetNote"]').input_value() == 'from main'
            page.evaluate("window.__oldWidgetInc = document.querySelector('[data-mb-id=\"widgetInc\"]')")
            page.screenshot(path=os.path.join(SHOTS, 'navigation.png'))

            page.locator('[data-mb-id="openDetails"]').click()
            wait_title(page, 'Details')
            assert page.locator('[data-mb-component="embed"]').count() == 0
            assert page.locator('[data-mb-id="widgetInc"]').count() == 0
            assert page.locator('[data-mb-id="detailsWidgetCount"]').inner_text() == '2'
            stale_detached = page.evaluate("document.contains(window.__oldWidgetInc) === false")
            assert stale_detached, 'old embedded screen DOM is still attached'
            page.screenshot(path=os.path.join(SHOTS, 'navigation-details.png'))

            page.locator('[data-mb-id="detailsToSettings"]').click()
            wait_title(page, 'Settings')
            assert page.locator('[data-mb-id="settingsNote"]').input_value() == 'from main'
            assert page.locator('[data-mb-id="backFromSettings"]').is_visible()

            page.locator('[data-mb-id="backFromSettings"]').click()
            wait_title(page, 'Details')
            page.locator('[data-mb-id="backFromDetails"]').click()
            wait_title(page, 'Navigation')

            # Back on main: embed is rebuilt with preserved state and working events.
            assert page.locator('[data-mb-id="widgetCount"]').inner_text() == '2'
            assert page.locator('[data-mb-id="mainNote"]').input_value() == 'from main'
            new_widget_inc = page.locator('[data-mb-id="widgetInc"]')
            assert new_widget_inc.count() == 1
            new_widget_inc.click()
            assert page.locator('[data-mb-id="mainWidgetCount"]').inner_text() == '3'
            # The detached old embedded button must not run Wren (listener removed on destroy).
            page.evaluate("window.__oldWidgetInc.click()")
            time.sleep(0.1)
            assert page.locator('[data-mb-id="mainWidgetCount"]').inner_text() == '3'
            page.locator('[data-mb-id="refreshHistory"]').click()
            assert page.locator('[data-mb-id="historyText"]').inner_text() == 'Can go back: false'
            results['navigation'] = {
                'embedded_window': True, 'shared_state': True, 'history': ['main', 'details', 'settings', 'details', 'main'],
                'after_back_widget_count': page.locator('[data-mb-id="mainWidgetCount"]').inner_text(),
                'old_listener_removed': True, 'can_back_after_pop': False,
            }

            # --- HTTP time example: local test endpoint + public time API ---
            page.goto(BASE + '/web/?app=../examples/http-time/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'HTTP Time')
            page.locator('[data-mb-id="fetchLocal"]').click()
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\"status\"]').textContent.startsWith('OK from Local test API')",
                timeout=5000,
            )
            local_result = page.locator('[data-mb-id="result"]').inner_text()
            assert re.match(r'^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2} \(Asia/Tokyo\)$', local_result), local_result
            page.screenshot(path=os.path.join(SHOTS, 'http-time-local.png'))
            results['http_local'] = {
                'status': page.locator('[data-mb-id="status"]').inner_text(),
                'result': local_result,
            }

            public_info = {'skipped': SKIP_PUBLIC_HTTP}
            if not SKIP_PUBLIC_HTTP:
                page.locator('[data-mb-id="fetchPublic"]').click()
                page.wait_for_function(
                    "document.querySelector('[data-mb-id=\"status\"]').textContent !== 'Loading public time API...'",
                    timeout=20000,
                )
                public_status = page.locator('[data-mb-id="status"]').inner_text()
                public_result = page.locator('[data-mb-id="result"]').inner_text()
                public_info = {'status': public_status, 'result': public_result}
                # Environment network access is reported rather than hidden; when
                # reachable, the response must be parsed and displayed.
                if public_status.startswith('OK from clockoftheworld.com'):
                    assert re.match(r'^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(\+09:00)? \(Asia/Tokyo\)$', public_result), public_result
                else:
                    public_info['note'] = 'public API not reachable from this environment'
                page.screenshot(path=os.path.join(SHOTS, 'http-time.png'))
            results['http_public'] = public_info

            # --- parse error ---
            page.goto(BASE + '/web/?app=../examples/errors/parse-error/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            parse_text = page.locator('.mb-error-panel').inner_text()
            assert 'UI_PARSE_ERROR' in parse_text
            assert 'app/main.ui:3:40' in parse_text, parse_text
            assert 'Mismatched closing tag </row>' in parse_text
            results['parse_error'] = parse_text
            page.screenshot(path=os.path.join(SHOTS, 'error-parse.png'))

            # --- undefined handler ---
            page.goto(BASE + '/web/?app=../examples/errors/undefined-handler/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            handler_text = page.locator('.mb-error-panel').inner_text()
            assert 'UI_EVENT_HANDLER_NOT_FOUND' in handler_text
            assert 'missingAction' in handler_text and 'app/main.ui:3:17' in handler_text, handler_text
            results['undefined_handler'] = handler_text
            page.screenshot(path=os.path.join(SHOTS, 'error-handler.png'))

            # --- runtime error ---
            page.goto(BASE + '/web/?app=../examples/errors/runtime-error/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Ready'
            page.locator('[data-mb-id="explode"]').click()
            page.wait_for_selector('.mb-error-panel')
            runtime_text = page.locator('.mb-error-panel').inner_text()
            assert 'UI_ELEMENT_NOT_FOUND' in runtime_text, runtime_text
            assert 'app/main.wren:5' in runtime_text, runtime_text
            assert 'doesNotExist' in runtime_text, runtime_text
            assert '<button id="explode">' in runtime_text, runtime_text
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Ready'
            results['runtime_error'] = runtime_text
            page.screenshot(path=os.path.join(SHOTS, 'error-runtime.png'))

            # --- missing manifest ---
            page.goto(BASE + '/web/?app=../examples/does-not-exist/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            missing_text = page.locator('.mb-error-panel').inner_text()
            assert 'MANIFEST_NOT_FOUND' in missing_text, missing_text
            results['missing_manifest'] = missing_text

            browser.close()

        print(json.dumps({
            'ok': True, 'results': results,
            'console_errors': console_errors, 'page_errors': page_errors,
            'native_dialogs': native_dialogs,
        }, ensure_ascii=False, indent=2))
        assert not page_errors, page_errors
        assert not native_dialogs, f'window.alert() was used: {native_dialogs}'
        return 0
    except Exception:
        import traceback
        traceback.print_exc()
        print('RESULTS_SO_FAR', json.dumps(results, ensure_ascii=False))
        print('CONSOLE_ERRORS', console_errors)
        print('PAGE_ERRORS', page_errors)
        return 1
    finally:
        server.terminate()
        try:
            server.wait(timeout=3)
        except Exception:
            server.kill()


if __name__ == '__main__':
    sys.exit(main())
