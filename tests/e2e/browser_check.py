#!/usr/bin/env python3
"""Browser end-to-end check for mosaicboard (optional; requires Playwright + Chromium).

Starts the local static server, opens the sample apps in headless Chromium,
verifies behavior and writes screenshots to docs/screenshots/.

Environment variables:
  NODE_BIN           node executable (default: node)
  CHROME_EXECUTABLE  Chromium executable path (default: Playwright's bundled Chromium)
  PORT               local port (default: 8137)
  LD_LIBRARY_PATH    may be needed on minimal Linux systems for Chromium's shared libs
"""

import json
import os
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


def wait_server():
    for _ in range(50):
        try:
            with urllib.request.urlopen(BASE + '/web/', timeout=1) as r:
                if r.status == 200:
                    return
        except Exception:
            time.sleep(0.2)
    raise RuntimeError('server did not start')


def main():
    os.makedirs(SHOTS, exist_ok=True)
    server = subprocess.Popen(
        [NODE_BIN, 'tools/serve.mjs', str(PORT)],
        cwd=REPO, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
    )
    results = {}
    console_errors = []
    page_errors = []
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

            # --- Counter ---
            page.goto(BASE + '/web/?app=../examples/counter/manifest.json')
            page.wait_for_selector('.mb-window')
            assert page.locator('.mb-window-title').inner_text() == 'Counter'
            count = page.locator('[data-mb-id="count"]')
            assert count.inner_text() == '0'
            page.evaluate(
                "window.__countEl = document.querySelector('[data-mb-id=\"count\"]');"
                "window.__plusEl = document.querySelector('[data-mb-id=\"plus\"]');"
            )
            page.locator('[data-mb-id="plus"]').click()
            page.locator('[data-mb-id="plus"]').click()
            assert count.inner_text() == '2', count.inner_text()
            page.locator('[data-mb-id="minus"]').click()
            assert count.inner_text() == '1', count.inner_text()
            same_count = page.evaluate("document.querySelector('[data-mb-id=\"count\"]') === window.__countEl")
            same_plus = page.evaluate("document.querySelector('[data-mb-id=\"plus\"]') === window.__plusEl")
            assert same_count and same_plus, 'DOM nodes were replaced on state update (full rebuild?)'
            page.locator('[data-mb-id="username"]').fill('Bob')
            page.locator('[data-mb-id="greet"]').click()
            assert page.locator('[data-mb-id="greeting"]').inner_text() == 'Hello, Bob!'
            results['counter'] = {
                'count': count.inner_text(),
                'greeting': page.locator('[data-mb-id="greeting"]').inner_text(),
                'dom_preserved': True,
            }
            page.screenshot(path=os.path.join(SHOTS, 'counter.png'))

            # --- Showcase ---
            page.goto(BASE + '/web/?app=../examples/showcase/manifest.json')
            page.wait_for_selector('.mb-window')
            assert page.locator('.mb-window-title').inner_text() == 'Showcase'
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
                "(() => { const img = document.querySelector('[data-mb-component=\"image\"]');"
                " return !!img && img.complete && img.naturalWidth > 0; })()"
            )
            assert logo_ok, 'logo image did not load'
            page.locator('[data-mb-id="note"]').fill('hello')
            dialogs = []
            page.on('dialog', lambda d: (dialogs.append(d.message), d.accept()))
            page.locator('[data-mb-id="notify"]').click()
            assert dialogs == ['Note: hello'], dialogs
            page.screenshot(path=os.path.join(SHOTS, 'showcase.png'))

            page.locator('[data-mb-id="openSettings"]').click()
            page.wait_for_function("document.querySelector('.mb-window-title')?.textContent === 'Settings'")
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
            page.wait_for_function("document.querySelector('.mb-window-title')?.textContent === 'Showcase'")
            assert page.locator('[data-mb-id="note"]').input_value() == 'hello'
            assert page.locator('[data-mb-id="message"]').inner_text() == 'Note is: hello'
            results['showcase'] = {
                'show_hide': True, 'alert': dialogs[0], 'navigation': True,
                'state_persisted': True, 'logo_loaded': logo_ok,
            }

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
            page.wait_for_selector('.mb-window')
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
        }, ensure_ascii=False, indent=2))
        assert not page_errors, page_errors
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
