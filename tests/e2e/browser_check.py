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

TIP_BOX = """
(sel) => {
  const el = document.querySelector(sel);
  if (!el) return null;
  const r = el.getBoundingClientRect();
  return { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) };
}
"""

CONTENT_ANIMATIONS = """
() => {
  const el = document.querySelector('.app-root > .mb-window');
  return el ? el.getAnimations().length : -1;
}
"""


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


def shoot(page, name):
    """Screenshot with the pointer parked outside interactive elements."""
    try:
        page.mouse.move(2, 700)
        page.wait_for_timeout(120)
    except Exception:
        pass
    page.screenshot(path=os.path.join(SHOTS, name))


def wait_settled(page):
    """Waits until the container transform (and its scrim) finished."""
    page.wait_for_function(
        "() => !document.querySelector('.app-root > .mb-window.mb-transform-running')",
        timeout=5000,
    )
    page.wait_for_timeout(80)


def assert_fullscreen(page, label):
    wait_settled(page)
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


def rect_of(page, selector):
    return page.evaluate(TIP_BOX, selector)


def brand(page):
    return page.evaluate(
        """() => {
            const el = document.querySelector('.app-root > .mb-window');
            const style = getComputedStyle(el);
            return {
                primary: style.getPropertyValue('--mb-primary').trim().toUpperCase(),
                container: style.getPropertyValue('--mb-primary-container').trim().toUpperCase(),
                background: style.getPropertyValue('--mb-background').trim().toUpperCase(),
                onSurfaceVariant: style.getPropertyValue('--mb-on-surface-variant').trim().toUpperCase(),
            };
        }"""
    )


def capture_transform(page, action, timeout=1500):
    """Runs `action` and samples the running container transform.

    Returns the animation keyframes of the window (first frame = where it starts,
    last frame = where it ends) plus one mid-flight bounding box.
    """
    action()
    deadline = time.time() + timeout / 1000
    frames = None
    mid = None
    while time.time() < deadline:
        state = page.evaluate(
            """() => {
                const el = document.querySelector('.app-root > .mb-window');
                if (!el) return null;
                const animations = el.getAnimations();
                const running = animations.find((a) => a.effect && a.effect.getKeyframes);
                if (!running) return null;
                const keyframes = running.effect.getKeyframes().map((frame) => ({
                    left: frame.left, top: frame.top, width: frame.width, height: frame.height,
                }));
                const r = el.getBoundingClientRect();
                return { keyframes, currentTime: running.currentTime,
                         box: { x: Math.round(r.x), y: Math.round(r.y),
                                w: Math.round(r.width), h: Math.round(r.height) } };
            }"""
        )
        if state:
            frames = frames or state['keyframes']
            mid = state['box']
            if state['currentTime'] and state['currentTime'] > 60:
                break
        time.sleep(0.02)
    return frames, mid


def px(value):
    if isinstance(value, (int, float)):
        return float(value)
    return float(str(value).replace('px', '').strip())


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
            for expected in ['Expressive', 'Brand theme', 'Counter', 'Components', 'Navigation & embed',
                             'Alert dialog', 'HTTP time', 'Showcase']:
                assert expected in link_texts, (expected, link_texts)
            assert page.locator('.demo-links a[aria-current="page"]').inner_text() == 'Counter'
            page.keyboard.press('Escape')
            assert not page.locator('.demo-links').is_visible()

            count = page.locator('[data-mb-id="count"]')
            assert count.inner_text() == '0'
            page.evaluate(
                "window.__countEl = document.querySelector('[data-mb-id=\\\\\\\"count\\\\\\\"]');"
                "window.__plusEl = document.querySelector('[data-mb-id=\\\\\\\"plus\\\\\\\"]');"
            )
            page.locator('[data-mb-id="plus"]').click()
            page.locator('[data-mb-id="plus"]').click()
            assert count.inner_text() == '2', count.inner_text()
            page.locator('[data-mb-id="minus"]').click()
            assert count.inner_text() == '1', count.inner_text()
            same_count = page.evaluate("document.querySelector('[data-mb-id=\\\\\\\"count\\\\\\\"]') === window.__countEl")
            same_plus = page.evaluate("document.querySelector('[data-mb-id=\\\\\\\"plus\\\\\\\"]') === window.__plusEl")
            assert same_count and same_plus, 'DOM nodes were replaced on state update (full rebuild?)'
            # The counter's text change fades instead of snapping.
            page.locator('[data-mb-id="plus"]').click()
            fade = page.evaluate("document.querySelector('[data-mb-id=\"count\"]').getAnimations().length")
            page.locator('[data-mb-id="minus"]').click()
            page.locator('[data-mb-id="username"]').fill('Bob')
            page.locator('[data-mb-id="greet"]').click()
            assert page.locator('[data-mb-id="greeting"]').inner_text() == 'Hello, Bob!'
            brand_tokens = brand(page)
            assert brand_tokens['primary'] == '#449966', brand_tokens
            results['counter'] = {
                'count': count.inner_text(),
                'greeting': page.locator('[data-mb-id="greeting"]').inner_text(),
                'dom_preserved': True,
                'fullscreen': True,
                'launcher_links': len(link_texts),
                'text_fade_animations': fade,
                'brand': brand_tokens,
            }
            shoot(page, 'counter.png')

            # --- Showcase (show/hide, custom alert dialog, navigation) ---
            page.goto(BASE + '/web/?app=../examples/showcase/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            assert page.locator('.mb-window-title').inner_text() == 'Showcase'
            assert_fullscreen(page, 'showcase')
            details = page.locator('[data-mb-id="details"]')
            assert details.is_visible()
            page.locator('[data-mb-id="toggle"]').click()
            page.wait_for_timeout(80)
            mid_hide = details.evaluate('el => el.getBoundingClientRect().height')
            page.wait_for_function("document.querySelector('[data-mb-id=\"details\"]').hidden === true", timeout=3000)
            assert not details.is_visible(), 'details should be hidden'
            assert page.locator('[data-mb-id="message"]').inner_text() == 'Details hidden'
            assert 0 < mid_hide, f'show/hide should animate the height (mid height {mid_hide})'
            page.locator('[data-mb-id="toggle"]').click()
            page.wait_for_function("document.querySelector('[data-mb-id=\"details\"]').hidden === false", timeout=3000)
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\"details\"]').getBoundingClientRect().height > 10", timeout=3000)
            assert details.is_visible()
            assert page.locator('[data-mb-id="message"]').inner_text() == 'Details shown'
            logo_ok = page.evaluate(
                "(() => { const img = document.querySelector('[data-mb-component=image]');"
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
            shoot(page, 'showcase-dialog.png')
            page.keyboard.press('Enter')
            page.wait_for_selector('.mb-dialog', state='hidden')
            assert_no_dialog(page)

            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            page.locator('[data-mb-dialog-ok]').click()
            page.wait_for_selector('.mb-dialog', state='hidden')
            assert_no_dialog(page)

            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-dialog', state='hidden')
            assert_no_dialog(page)
            assert native_dialogs == []
            shoot(page, 'showcase.png')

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
            shoot(page, 'showcase-settings.png')
            page.locator('[data-mb-id="back"]').click()
            wait_title(page, 'Showcase')
            wait_settled(page)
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
                             'radio-group', 'radio', 'slider', 'select', 'progress', 'space']:
                assert required in tags, f'missing component <{required}> (have: {sorted(tags)})'

            # Inputs + on-change handlers
            page.locator('[data-mb-id="name"]').fill('Ada')
            page.locator('[data-mb-id="name"]').press('Tab')
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\\\"nameEcho\\\"]').textContent === 'Name: Ada'"
            )
            page.locator('[data-mb-id="bio"]').fill('line one\nline two')
            page.evaluate("document.querySelector('[data-mb-id=\\\"bio\\\"]').blur()")
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\\\"bioEcho\\\"]').textContent.includes('line one')"
            )
            page.locator('[data-mb-id="sayHello"]').click()
            assert page.locator('[data-mb-id="greeting"]').inner_text() == 'Hello, Ada!'

            # Chip + badge
            page.locator('[data-mb-id="chip"]').click()
            page.locator('[data-mb-id="chip"]').click()
            assert page.locator('[data-mb-id="badge"]').inner_text() == '2'
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Chip clicked 2 time(s)'

            # Checkbox / switch / radio (custom-drawn, native input kept underneath)
            assert page.locator('[data-mb-id="agree"] .mb-checkbox-box').count() == 1
            page.locator('[data-mb-id="agree"] input').check()
            assert page.locator('[data-mb-id="agree"]').evaluate("el => el.classList.contains('mb-checkbox-on')")
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Agree changed to true'
            assert page.locator('[data-mb-id="selectionSummary"]').inner_text() == 'Selection: agree=true, notify=false'
            page.locator('[data-mb-id="notifySwitch"] input').check()
            assert page.locator('[data-mb-id="notifySwitch"]').evaluate("el => el.classList.contains('mb-switch-on')")
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Notify changed to true'
            assert page.locator('[data-mb-id="selectionSummary"]').inner_text() == 'Selection: agree=true, notify=true'
            page.locator('[data-mb-id="size"] input[value="M"]').check()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Size: M'

            # Custom dropdown instead of a native <select>
            assert page.locator('[data-mb-id="fruit"]').evaluate("el => el.tagName.toLowerCase()") == 'div'
            assert page.locator('select').count() == 0, 'native <select> must not be rendered'
            page.locator('[data-mb-id="fruit"]').click()
            page.wait_for_selector('.mb-menu[role="listbox"]')
            menu_items = page.locator('.mb-menu .mb-menu-item').all_inner_texts()
            assert menu_items == ['Apple', 'Banana', 'Cherry'], menu_items
            assert page.locator('[data-mb-id="fruit"]').get_attribute('aria-expanded') == 'true'
            page.locator('.mb-menu .mb-menu-item[data-mb-value="cherry"]').click()
            page.wait_for_function("document.querySelector('[data-mb-id=\\\"fruitEcho\\\"]').textContent === 'Fruit: cherry'")
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Fruit: cherry'
            assert page.locator('[data-mb-id="fruit"] .mb-select-value').inner_text() == 'Cherry'
            page.wait_for_selector('.mb-menu', state='detached')
            assert page.locator('.mb-menu').count() == 0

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
                "document.querySelector('[data-mb-id=\\\"volumeText\\\"]').textContent === 'Volume: 70'"
            )
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Volume: 70'

            # Progress (determinate + indeterminate spinner)
            page.locator('[data-mb-id="advanceProgress"]').click()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Progress: 25'
            bar_width = page.evaluate(
                "document.querySelector('[data-mb-id=\\\"upload\\\"] .mb-progress-bar').style.width"
            )
            assert bar_width == '25%', bar_width
            spinner_ok = page.evaluate(
                "(() => { const el = document.querySelector('[data-mb-id=\\\"spinner\\\"]');"
                " return el.classList.contains('mb-progress-indeterminate') && !!el.querySelector('.mb-progress-spinner'); })()"
            )
            assert spinner_ok

            # show/hide extra panel, grid, frame, scroll, divider
            extra = page.locator('[data-mb-id="extra"]')
            assert extra.is_visible()
            page.locator('[data-mb-id="toggleExtra"]').click()
            page.wait_for_function("document.querySelector('[data-mb-id=\\\"extra\\\"]').hidden === true", timeout=3000)
            assert not extra.is_visible()
            page.locator('[data-mb-id="toggleExtra"]').click()
            page.wait_for_function("document.querySelector('[data-mb-id=\\\"extra\\\"]').hidden === false", timeout=3000)
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\\\"extra\\\"]').getBoundingClientRect().height > 5", timeout=3000)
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
            shoot(page, 'components.png')
            page.evaluate("document.querySelector('[data-mb-id=\\\"agree\\\"]').scrollIntoView({block: 'center'})")
            shoot(page, 'components-controls.png')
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
            shoot(page, 'dialog.png')
            page.locator('[data-mb-dialog-ok]').click()
            page.wait_for_selector('.mb-dialog', state='hidden')

            page.locator('[data-mb-id="showQueued"]').click()
            page.wait_for_selector('.mb-dialog')
            assert page.locator('.mb-dialog-message').inner_text() == 'First alert'
            page.keyboard.press('Enter')
            page.wait_for_function(
                "document.querySelector('.mb-dialog-message')?.textContent === 'Second alert'"
            )
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-dialog', state='hidden')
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
            page.evaluate("window.__oldWidgetInc = document.querySelector('[data-mb-id=\\\"widgetInc\\\"]')")
            shoot(page, 'navigation.png')

            page.locator('[data-mb-id="openDetails"]').click()
            wait_title(page, 'Details')
            page.wait_for_function("document.querySelector('[data-mb-component=\\\"embed\\\"]') === null")
            assert page.locator('[data-mb-component="embed"]').count() == 0
            assert page.locator('[data-mb-id="widgetInc"]').count() == 0
            assert page.locator('[data-mb-id="detailsWidgetCount"]').inner_text() == '2'
            stale_detached = page.evaluate("document.contains(window.__oldWidgetInc) === false")
            assert stale_detached, 'old embedded screen DOM is still attached'
            wait_settled(page)
            shoot(page, 'navigation-details.png')

            page.locator('[data-mb-id="detailsToSettings"]').click()
            wait_title(page, 'Settings')
            assert page.locator('[data-mb-id="settingsNote"]').input_value() == 'from main'
            assert page.locator('[data-mb-id="backFromSettings"]').is_visible()

            page.locator('[data-mb-id="backFromSettings"]').click()
            wait_title(page, 'Details')
            page.locator('[data-mb-id="backFromDetails"]').click()
            wait_title(page, 'Navigation')
            wait_settled(page)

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
                'embedded_window': True, 'shared_state': True,
                'history': ['main', 'details', 'settings', 'details', 'main'],
                'after_back_widget_count': page.locator('[data-mb-id="mainWidgetCount"]').inner_text(),
                'old_listener_removed': True, 'can_back_after_pop': False,
            }

            # --- HTTP time example: local test endpoint + public time API ---
            page.goto(BASE + '/web/?app=../examples/http-time/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'HTTP Time')
            page.locator('[data-mb-id="fetchLocal"]').click()
            page.wait_for_function(
                "document.querySelector('[data-mb-id=\\\"status\\\"]').textContent.startsWith('OK from Local test API')",
                timeout=5000,
            )
            local_result = page.locator('[data-mb-id="result"]').inner_text()
            assert re.match(r'^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2} \(Asia/Tokyo\)$', local_result), local_result
            shoot(page, 'http-time-local.png')
            results['http_local'] = {
                'status': page.locator('[data-mb-id="status"]').inner_text(),
                'result': local_result,
            }

            public_info = {'skipped': SKIP_PUBLIC_HTTP}
            if not SKIP_PUBLIC_HTTP:
                page.locator('[data-mb-id="fetchPublic"]').click()
                page.wait_for_function(
                    "document.querySelector('[data-mb-id=\\\"status\\\"]').textContent !== 'Loading public time API...'",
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
                shoot(page, 'http-time.png')
            results['http_public'] = public_info

            # --- parse error ---
            page.goto(BASE + '/web/?app=../examples/errors/parse-error/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            parse_text = page.locator('.mb-error-panel').inner_text()
            assert 'UI_PARSE_ERROR' in parse_text
            assert 'app/main.ui:3:40' in parse_text, parse_text
            assert 'Mismatched closing tag </row>' in parse_text
            results['parse_error'] = parse_text
            shoot(page, 'error-parse.png')

            # --- undefined handler ---
            page.goto(BASE + '/web/?app=../examples/errors/undefined-handler/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            handler_text = page.locator('.mb-error-panel').inner_text()
            assert 'UI_EVENT_HANDLER_NOT_FOUND' in handler_text
            assert 'missingAction' in handler_text and 'app/main.ui:3:17' in handler_text, handler_text
            results['undefined_handler'] = handler_text
            shoot(page, 'error-handler.png')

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
            shoot(page, 'error-runtime.png')

            # --- missing manifest ---
            page.goto(BASE + '/web/?app=../examples/does-not-exist/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            missing_text = page.locator('.mb-error-panel').inner_text()
            assert 'MANIFEST_NOT_FOUND' in missing_text, missing_text
            results['missing_manifest'] = missing_text

            # --- Expressive example: brand colour, new components, motion ---
            page.goto(BASE + '/web/?app=../examples/expressive/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Expressive')
            assert_fullscreen(page, 'expressive')
            expressive_brand = brand(page)
            assert expressive_brand['primary'] == '#449966', expressive_brand
            assert expressive_brand['onSurfaceVariant'] == '#5F5F5F', expressive_brand

            expressive_tags = set(page.evaluate(
                "() => [...document.querySelectorAll('[data-mb-component]')].map(e => e.getAttribute('data-mb-component'))"
            ))
            for required in ['list', 'list-item', 'accordion', 'accordion-item', 'sidebar', 'fab', 'fab-action',
                             'tabs', 'tab', 'select', 'checkbox', 'switch', 'radio', 'radio-group', 'card', 'image']:
                assert required in expressive_tags, f'missing <{required}> (have: {sorted(expressive_tags)})'
            assert page.locator('select').count() == 0
            assert page.locator('.mb-sidebar-panel').count() == 1

            # Photo card: the image bleeds to the card edges and is cover-cropped.
            photo = page.evaluate(
                """() => {
                    const card = document.querySelector('.mb-card-media');
                    const img = card.querySelector('.mb-card-image');
                    const c = card.getBoundingClientRect();
                    const i = img.getBoundingClientRect();
                    return { cardW: Math.round(c.width), imgW: Math.round(i.width), imgH: Math.round(i.height),
                             fit: getComputedStyle(img).objectFit, loaded: img.complete && img.naturalWidth > 0,
                             radius: getComputedStyle(card).borderTopLeftRadius };
                }"""
            )
            assert photo['loaded'], photo
            assert abs(photo['cardW'] - photo['imgW']) <= 2, photo
            assert photo['fit'] == 'cover' and 150 <= photo['imgH'] <= 260, photo
            assert photo['radius'] == '28px', photo

            # Tabs: only the selected panel is open, the indicator slides.
            panels_open = page.evaluate(
                """() => ['panelOverview', 'panelMotion', 'panelControls'].map((id) => {
                    const el = document.querySelector(`[data-mb-id="${id}"]`);
                    return { id, hidden: el.hidden };
                })"""
            )
            assert [p['id'] for p in panels_open if not p['hidden']] == ['panelOverview'], panels_open
            page.evaluate("document.querySelector('.mb-window-content').scrollTop = 0")
            page.wait_for_timeout(350)
            shoot(page, 'expressive.png')
            indicator_before = rect_of(page, '.mb-tab-indicator')
            assert indicator_before['w'] > 20, indicator_before
            page.locator('.mb-tab', has_text='Motion').click()
            page.wait_for_timeout(90)
            indicator_mid = rect_of(page, '.mb-tab-indicator')
            page.wait_for_timeout(450)
            indicator_after = rect_of(page, '.mb-tab-indicator')
            assert indicator_after['x'] > indicator_before['x'], (indicator_before, indicator_after)
            assert indicator_before['x'] < indicator_mid['x'] <= indicator_after['x'] + 1, (indicator_before, indicator_mid, indicator_after)
            page.wait_for_function(
                "() => document.querySelector('[data-mb-id=\"panelMotion\"]').hidden === false"
                " && document.querySelector('[data-mb-id=\"panelOverview\"]').hidden === true"
            )
            assert page.locator('[data-mb-id="status"]').inner_text() == 'View: motion'
            tab_aria = page.evaluate("() => [...document.querySelectorAll('.mb-tab')].map(t => t.getAttribute('aria-selected'))")
            assert tab_aria == ['false', 'true', 'false'], tab_aria
            page.evaluate("document.querySelector('.mb-window-content').scrollTop = 0")
            page.wait_for_timeout(350)
            shoot(page, 'expressive-motion.png')
            results['tabs'] = {'indicator': [indicator_before, indicator_mid, indicator_after], 'aria': tab_aria}

            # List rows: click handler, text fade, chevron
            page.locator('.mb-tab', has_text='Overview').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="listStarred"]').click()
            fade_animations = page.evaluate("document.querySelector('[data-mb-id=\"status\"]').getAnimations().length")
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Starred'
            assert fade_animations >= 1, 'text change should fade (Web Animations)'
            list_layout = page.evaluate(
                """() => {
                    const list = document.querySelector('[data-mb-id="inboxList"]');
                    const items = [...list.querySelectorAll('.mb-list-item')];
                    const gaps = items.slice(1).map((item, index) => {
                        const prev = items[index].getBoundingClientRect();
                        return Math.round(item.getBoundingClientRect().top - prev.bottom);
                    });
                    return { radius: getComputedStyle(list).borderTopLeftRadius, gaps: gaps };
                }"""
            )
            assert list_layout['radius'] == '24px', list_layout
            assert all(abs(g) <= 1 for g in list_layout['gaps']), list_layout
            results['list'] = {'status': 'Starred', 'text_fade_animations': fade_animations, 'layout': list_layout}

            # Accordion: header click expands with a height animation
            first_body = page.locator('.mb-accordion-body').first
            assert first_body.evaluate('el => el.hidden') is True
            page.locator('.mb-accordion-header').first.click()
            page.wait_for_timeout(90)
            acc_mid = first_body.evaluate('el => el.getBoundingClientRect().height')
            page.wait_for_function(
                "() => document.querySelectorAll('.mb-accordion-header')[0].getAttribute('aria-expanded') === 'true'"
            )
            page.wait_for_timeout(350)
            acc_after = first_body.evaluate('el => el.getBoundingClientRect().height')
            assert 0 < acc_mid < acc_after, (acc_mid, acc_after)
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Motion section open: true'
            shoot(page, 'expressive-accordion.png')
            page.locator('.mb-accordion-header').first.click()
            page.wait_for_function("() => document.querySelectorAll('.mb-accordion-body')[0].hidden === true", timeout=3000)
            results['accordion'] = {'mid_height': acc_mid, 'open_height': acc_after, 'collapsed_again': True}

            # Container transform from a button: grows out of the pressed rect
            origin_button = rect_of(page, '[data-mb-id="openDetailsFromCard"]')
            keyframes, mid_box = capture_transform(page, lambda: page.locator('[data-mb-id="openDetailsFromCard"]').click())
            assert keyframes is not None, 'no container transform animation ran'
            first, last = keyframes[0], keyframes[-1]
            assert abs(px(first['left']) - origin_button['x']) <= 2, (first, origin_button)
            assert abs(px(first['top']) - origin_button['y']) <= 2, (first, origin_button)
            assert abs(px(first['width']) - origin_button['w']) <= 2, (first, origin_button)
            assert abs(px(first['height']) - origin_button['h']) <= 2, (first, origin_button)
            assert px(last['width']) >= 900 and px(last['height']) >= 700, last
            assert mid_box is not None and origin_button['w'] < mid_box['w'] < 960, (mid_box, origin_button)
            wait_title(page, 'Details')
            assert_fullscreen(page, 'expressive-details')
            details_brand = brand(page)
            assert details_brand['primary'] == '#3A6DF0', details_brand
            assert page.locator('.mb-window-back').count() == 1
            shoot(page, 'expressive-details.png')
            results['transform_forward'] = {'origin': origin_button, 'mid': mid_box, 'keyframes': keyframes}

            # Reverse: the header back button shrinks the window into the origin
            back_keyframes, back_mid = capture_transform(page, lambda: page.locator('.mb-window-back').click())
            assert back_keyframes is not None, 'no reverse transform animation ran'
            back_first, back_last = back_keyframes[0], back_keyframes[-1]
            assert px(back_first['width']) >= 900, back_first
            assert abs(px(back_last['left']) - origin_button['x']) <= 2, (back_last, origin_button)
            assert abs(px(back_last['top']) - origin_button['y']) <= 2, (back_last, origin_button)
            assert abs(px(back_last['width']) - origin_button['w']) <= 2, (back_last, origin_button)
            assert abs(px(back_last['height']) - origin_button['h']) <= 2, (back_last, origin_button)
            wait_title(page, 'Expressive')
            wait_settled(page)
            assert brand(page)['primary'] == '#449966'
            results['transform_back'] = {'mid': back_mid, 'keyframes': back_keyframes}

            # Container transform from a single list item (not the whole list)
            page.locator('.mb-tab', has_text='Motion').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="motionListItem"]').scroll_into_view_if_needed()
            page.wait_for_timeout(150)
            origin_item = rect_of(page, '[data-mb-id="motionListItem"]')
            item_keyframes, item_mid = capture_transform(page, lambda: page.locator('[data-mb-id="motionListItem"]').click())
            assert item_keyframes is not None
            item_first = item_keyframes[0]
            assert abs(px(item_first['left']) - origin_item['x']) <= 2, (item_first, origin_item)
            assert abs(px(item_first['height']) - origin_item['h']) <= 2, (item_first, origin_item)
            assert origin_item['h'] < 100, 'the list item, not the whole list, is the origin'
            wait_title(page, 'Details')
            wait_settled(page)
            page.locator('[data-mb-id="goBack"]').click()
            wait_title(page, 'Expressive')
            wait_settled(page)
            results['transform_from_list'] = {'origin': origin_item, 'mid': item_mid, 'keyframes': item_keyframes}

            # Sidebar: slides in with a scrim, closes with Escape
            page.locator('.mb-tab', has_text='Controls').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="openMenu"]').click()
            page.wait_for_timeout(90)
            sidebar_mid = page.evaluate(
                "() => Math.round(document.querySelector('.mb-sidebar-panel').getBoundingClientRect().x)"
            )
            page.wait_for_timeout(420)
            sidebar_open = page.evaluate(
                """() => {
                    const panel = document.querySelector('.mb-sidebar-panel');
                    const scrim = document.querySelector('.mb-sidebar-scrim');
                    return { x: Math.round(panel.getBoundingClientRect().x), w: Math.round(panel.getBoundingClientRect().width),
                             scrim: Number(getComputedStyle(scrim).opacity),
                             open: document.querySelector('.mb-sidebar').dataset.open,
                             ariaHidden: panel.getAttribute('aria-hidden'),
                             status: document.querySelector('[data-mb-id="status"]').textContent };
                }"""
            )
            assert sidebar_open['x'] == 0 and sidebar_open['w'] >= 280, sidebar_open
            assert sidebar_open['scrim'] > 0.9, sidebar_open
            assert sidebar_open['open'] == 'true' and sidebar_open['ariaHidden'] == 'false', sidebar_open
            assert sidebar_open['status'] == 'Menu open: true', sidebar_open
            assert sidebar_mid < 0, f'sidebar should slide in (mid x {sidebar_mid})'
            shoot(page, 'expressive-sidebar.png')
            page.keyboard.press('Escape')
            page.wait_for_timeout(420)
            sidebar_closed = page.evaluate(
                """() => {
                    const panel = document.querySelector('.mb-sidebar-panel');
                    const scrim = document.querySelector('.mb-sidebar-scrim');
                    return { x: Math.round(panel.getBoundingClientRect().x), scrim: Number(getComputedStyle(scrim).opacity),
                             open: document.querySelector('.mb-sidebar').dataset.open };
                }"""
            )
            assert sidebar_closed['x'] < 0 and sidebar_closed['scrim'] < 0.1, sidebar_closed
            assert sidebar_closed['open'] == 'false', sidebar_closed
            results['sidebar'] = {'mid_x': sidebar_mid, 'open': sidebar_open, 'closed': sidebar_closed}

            # Expandable FAB: actions stagger out, an action runs its handler
            page.locator('.mb-fab').click()
            page.wait_for_timeout(90)
            fab_stagger = page.evaluate(
                "() => document.querySelector('.mb-fab-actions').getAnimations({subtree: true}).length"
            )
            page.wait_for_timeout(360)
            fab_open = page.evaluate(
                """() => {
                    const host = document.querySelector('.mb-fab-host');
                    const actions = host.querySelector('.mb-fab-actions');
                    return { open: host.dataset.open, hidden: actions.hidden,
                             count: actions.querySelectorAll('.mb-fab-action').length,
                             labels: [...actions.querySelectorAll('.mb-fab-action')].map(b => b.textContent),
                             fabBg: getComputedStyle(host.querySelector('.mb-fab')).backgroundColor };
                }"""
            )
            assert fab_open['open'] == 'true' and fab_open['hidden'] is False, fab_open
            assert fab_open['count'] == 3, fab_open
            assert fab_stagger >= 2, f'actions should animate out (got {fab_stagger})'
            shoot(page, 'expressive-fab.png')
            page.locator('.mb-fab-action', has_text='Say hello').click()
            page.wait_for_timeout(300)
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Hello from the FAB'
            fab_closed = page.evaluate("() => document.querySelector('.mb-fab-host').dataset.open")
            assert fab_closed == 'false', fab_closed
            results['fab'] = {'open': fab_open, 'stagger_animations': fab_stagger, 'closed_after_action': True}

            # Custom dropdown: menu opens with animation, keyboard selects
            page.locator('[data-mb-id="sort"]').scroll_into_view_if_needed()
            page.locator('[data-mb-id="sort"]').click()
            page.wait_for_selector('.mb-menu[role="listbox"]')
            menu_state = page.evaluate(
                """() => {
                    const menu = document.querySelector('.mb-menu');
                    const trigger = document.querySelector('[data-mb-id="sort"]');
                    return { items: menu.querySelectorAll('.mb-menu-item').length,
                             animated: menu.getAnimations().length >= 1,
                             expanded: trigger.getAttribute('aria-expanded'),
                             selected: menu.querySelector('.mb-menu-item-selected')?.textContent,
                             fixed: getComputedStyle(menu).position };
                }"""
            )
            assert menu_state['items'] == 4 and menu_state['expanded'] == 'true', menu_state
            assert menu_state['selected'] == 'Most recent', menu_state
            assert menu_state['fixed'] == 'fixed', menu_state
            page.wait_for_timeout(260)  # let the menu open animation finish
            menu_opacity = page.evaluate("Number(getComputedStyle(document.querySelector('.mb-menu')).opacity)")
            assert menu_opacity > 0.99, menu_opacity
            shoot(page, 'expressive-select.png')
            page.keyboard.press('ArrowDown')
            page.keyboard.press('Enter')
            page.wait_for_timeout(250)
            assert page.locator('[data-mb-id="sort"] .mb-select-value').inner_text() == 'Alphabetical'
            assert page.locator('[data-mb-id="sortEcho"]').inner_text() == 'Sort: alpha'
            page.wait_for_selector('.mb-menu', state='detached')
            assert page.locator('.mb-menu').count() == 0
            # Mouse selection + Escape
            page.locator('[data-mb-id="sort"]').click()
            page.wait_for_selector('.mb-menu')
            page.locator('.mb-menu .mb-menu-item[data-mb-value="largest"]').click()
            page.wait_for_timeout(250)
            assert page.locator('[data-mb-id="sort"] .mb-select-value').inner_text() == 'Largest first'
            page.locator('[data-mb-id="sort"]').click()
            page.wait_for_selector('.mb-menu')
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-menu', state='detached')
            assert page.locator('.mb-menu').count() == 0
            results['select'] = {'menu': menu_state, 'keyboard': 'Alphabetical', 'mouse': 'Largest first'}

            # Custom checkbox / radio / switch
            page.locator('[data-mb-id="agree"]').scroll_into_view_if_needed()
            assert page.locator('[data-mb-id="agree"] .mb-checkbox-box svg path').count() == 1
            page.locator('[data-mb-id="agree"] input').check()
            page.wait_for_timeout(60)
            checkbox_state = page.evaluate(
                """() => {
                    const el = document.querySelector('[data-mb-id="agree"]');
                    const path = el.querySelector('.mb-checkbox-mark path');
                    return { on: el.classList.contains('mb-checkbox-on'), checked: el.querySelector('input').checked,
                             dash: path.style.strokeDashoffset, animations: el.getAnimations({subtree: true}).length,
                             status: document.querySelector('[data-mb-id="status"]').textContent };
                }"""
            )
            assert checkbox_state['on'] and checkbox_state['checked'], checkbox_state
            assert checkbox_state['dash'] not in ('', '0'), f'check mark should draw (dashoffset {checkbox_state["dash"]})'
            assert checkbox_state['animations'] >= 1, checkbox_state
            assert checkbox_state['status'] == 'Remember: true', checkbox_state
            page.locator('[data-mb-id="size"] input[value="L"]').check()
            page.wait_for_timeout(250)
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Size: L'
            radio_on = page.evaluate(
                "() => document.querySelector('[data-mb-id=\"size\"] .mb-radio[data-mb-value=\"L\"]').classList.contains('mb-radio-on')"
            )
            assert radio_on
            page.locator('[data-mb-id="notify"] input').check()
            page.wait_for_timeout(250)
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Notifications: true'
            page.evaluate("[...document.querySelectorAll('.mb-tab')][2].scrollIntoView({block:'center'})")
            page.wait_for_timeout(200)
            shoot(page, 'expressive-controls.png')
            results['controls'] = {'checkbox': checkbox_state, 'radio_L': True, 'switch': True}

            # Show / hide height animation driven from Wren
            page.locator('.mb-tab', has_text='Motion').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="toggleExtra"]').scroll_into_view_if_needed()
            page.locator('[data-mb-id="toggleExtra"]').click()
            page.wait_for_timeout(90)
            hide_mid = page.locator('[data-mb-id="extraPanel"]').evaluate('el => el.getBoundingClientRect().height')
            page.wait_for_function("document.querySelector('[data-mb-id=\"extraPanel\"]').hidden === true", timeout=3000)
            assert 0 < hide_mid, hide_mid
            page.locator('[data-mb-id="toggleExtra"]').click()
            page.wait_for_timeout(90)
            show_mid = page.locator('[data-mb-id="extraPanel"]').evaluate('el => el.getBoundingClientRect().height')
            page.wait_for_function("document.querySelector('[data-mb-id=\"extraPanel\"]').hidden === false", timeout=3000)
            page.wait_for_timeout(300)
            show_after = page.locator('[data-mb-id="extraPanel"]').evaluate('el => el.getBoundingClientRect().height')
            assert 0 < show_mid < show_after, (show_mid, show_after)
            page.locator('[data-mb-id="sayHello"]').click()
            assert page.locator('[data-mb-id="greeting"]').inner_text() == 'Hello there'
            results['show_hide'] = {'collapse_mid': hide_mid, 'expand_mid': show_mid, 'expanded': show_after}

            # --- Brand theme example: manifest theme drives every tone ---
            page.goto(BASE + '/web/?app=../examples/brand-theme/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Brand theme')
            assert_fullscreen(page, 'brand-theme')
            theme = brand(page)
            assert theme['primary'] == '#B24A00', theme
            assert theme['container'] != expressive_brand['container'], theme
            assert theme['background'] != expressive_brand['background'], theme
            button_bg = page.evaluate("getComputedStyle(document.querySelector('[data-mb-id=\"brandAction\"]')).backgroundColor")
            assert button_bg == 'rgb(178, 74, 0)', button_bg
            page.locator('[data-mb-id="brandCheck"] input').check()
            page.wait_for_timeout(250)
            assert page.locator('[data-mb-id="brandStatus"]').inner_text() == 'Checkbox: true'
            page.locator('.mb-fab').click()
            page.wait_for_timeout(300)
            assert page.locator('[data-mb-id="brandStatus"]').inner_text() == 'FAB pressed'
            shoot(page, 'brand-theme.png')
            results['brand_theme'] = {'primary': theme['primary'], 'button_bg': button_bg}

            # --- Reduced motion: same flows, no animation ---
            reduced = browser.new_context(viewport={'width': 960, 'height': 720}, reduced_motion='reduce')
            reduced_page = reduced.new_page()
            reduced_errors = []
            reduced_page.on('pageerror', lambda e: reduced_errors.append(str(e)))
            reduced_page.goto(BASE + '/web/?app=../examples/expressive/manifest.json')
            reduced_page.wait_for_selector('.app-root > .mb-window')
            reduced_page.locator('.mb-tab', has_text='Motion').click()
            reduced_page.wait_for_timeout(80)
            animation_count = reduced_page.evaluate(
                "() => document.querySelector('.mb-tab-indicator').getAnimations().length")
            assert animation_count == 0, f'reduced motion should skip animations (got {animation_count})'
            reduced_page.locator('[data-mb-id="openFromButton"]').click()
            reduced_page.wait_for_function(
                "() => document.querySelector('.mb-window-title')?.textContent === 'Details'")
            assert reduced_page.evaluate("!!document.querySelector('.mb-window.mb-transform-running')") is False
            reduced_page.locator('.mb-window-back').click()
            reduced_page.wait_for_function(
                "() => document.querySelector('.mb-window-title')?.textContent === 'Expressive'")
            reduced_page.locator('[data-mb-id="toggleExtra"]').scroll_into_view_if_needed()
            reduced_page.locator('[data-mb-id="toggleExtra"]').click()
            reduced_page.wait_for_timeout(60)
            assert reduced_page.evaluate("document.querySelector('[data-mb-id=\"extraPanel\"]').hidden") is True
            assert reduced_errors == [], reduced_errors
            reduced.close()
            results['reduced_motion'] = {'animations': 0, 'instant_show_hide': True, 'navigation': True}

            browser.close()

        print(json.dumps({
            'ok': True, 'results': results,
            'console_errors': console_errors, 'page_errors': page_errors,
            'native_dialogs': native_dialogs,
        }, ensure_ascii=False, indent=2))
        # The error examples log on purpose; only unexpected page errors fail the run.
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
