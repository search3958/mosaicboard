#!/usr/bin/env python3
"""Browser end-to-end check for mosaicboard (optional; requires Playwright + Chromium).

Starts the local static server, opens the sample apps in headless Chromium,
verifies behaviour and writes screenshots to docs/screenshots/.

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
VIEWPORT = {'width': 960, 'height': 720}

TIP_BOX = """
(sel) => {
  const el = document.querySelector(sel);
  if (!el) return null;
  const r = el.getBoundingClientRect();
  return { x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height) };
}
"""

SWAP_STATE = """
() => ({
  windows: [...document.querySelectorAll('.app-root > .mb-window')].map((w) => ({
    title: w.querySelector('.mb-window-title')?.textContent ?? null,
    running: w.classList.contains('mb-transform-running'),
    anims: w.getAnimations().map((a) => ({
      frames: a.effect.getKeyframes().map((f) => ({
        clipPath: f.clipPath ?? null, transform: f.transform ?? null,
        opacity: f.opacity ?? null, filter: f.filter ?? null,
      })),
      time: a.currentTime,
      duration: a.effect.getTiming().duration,
    })),
  })),
  scrim: (() => {
    const s = document.querySelector('.mb-scrim');
    if (!s) return null;
    const cs = getComputedStyle(s);
    return { opacity: Number(cs.opacity), backdrop: cs.backdropFilter };
  })(),
})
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


def wait_title(page, title, timeout=6000):
    """Waits until the screen with `title` is the only screen left on stage."""
    page.wait_for_function(
        "([t]) => { const w = [...document.querySelectorAll('.app-root > .mb-window')];"
        " return w.length === 1 && w[0].querySelector('.mb-window-title')?.textContent === t; }",
        arg=[title],
        timeout=timeout,
    )


def shoot(page, name):
    """Screenshot with the pointer parked outside interactive elements."""
    try:
        page.mouse.move(2, 700)
        page.wait_for_timeout(130)
    except Exception:
        pass
    page.screenshot(path=os.path.join(SHOTS, name))


def wait_settled(page, timeout=6000):
    """Waits until the screen transition finished and the old screen is gone."""
    page.wait_for_function(
        "() => document.querySelectorAll('.app-root > .mb-window').length === 1"
        " && !document.querySelector('.app-root > .mb-window.mb-transform-running')"
        " && !document.querySelector('.mb-scrim')",
        timeout=timeout,
    )
    page.wait_for_timeout(60)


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



def wait_text(page, selector, expected=None, contains=None, timeout=5000):
    """Waits until `selector`'s text equals `expected` or contains `contains`."""
    page.wait_for_function(
        "(args) => { const el = document.querySelector(args.sel); if (!el) return false;"
        " return args.contains !== null ? el.textContent.includes(args.contains)"
        " : el.textContent === args.text; }",
        arg={'sel': selector, 'text': expected, 'contains': contains},
        timeout=timeout,
    )


def wait_hidden(page, selector, hidden=True, timeout=4000):
    page.wait_for_function(
        "(args) => { const el = document.querySelector(args.sel); if (!el) return args.hidden;"
        " return el.hidden === args.hidden; }",
        arg={'sel': selector, 'hidden': hidden},
        timeout=timeout,
    )


def no_ripples(page):
    assert page.evaluate("() => document.querySelectorAll('.mb-ripple').length") == 0, 'ripple effect was removed'


def px(value):
    if isinstance(value, (int, float)):
        return float(value)
    return float(str(value).replace('px', '').strip())


def inset_values(clip_path):
    """Numbers of an `inset(...)` clip-path in order: top, right, bottom, left.

    Chromium shortens `inset(0px 0px 0px 0px round 0px)` to `inset(0px)`, so a
    shorter list is expanded like the CSS shorthand it is.
    """
    if not clip_path:
        return []
    numbers = re.findall(r'(-?\d+(?:\.\d+)?)(px|%)', clip_path)
    values = [(float(value), unit) for value, unit in numbers[:4]]
    if not values:
        return []
    if len(values) == 1:
        values = values * 4
    elif len(values) == 2:
        values = [values[0], values[1], values[0], values[1]]
    elif len(values) == 3:
        values = [values[0], values[1], values[2], values[1]]
    return values


def capture_swap(page, action, timeout=1500):
    """Runs `action` and samples the running screen transition.

    Returns (state, first_frames, mid_state): the sampled state with both
    screens, the keyframes of the incoming screen's primary animation, and a
    later sample used for mid-flight geometry.
    """
    action()
    deadline = time.time() + timeout / 1000
    first = None
    mid = None
    while time.time() < deadline:
        state = page.evaluate(SWAP_STATE)
        windows = state['windows']
        incoming = windows[-1] if windows else None
        if incoming and incoming['anims']:
            first = first or state
            if len(windows) >= 2:
                break
        time.sleep(0.02)
    if first is not None:
        # One later sample, mid-flight: scrim opacity, dimming, moving geometry.
        time.sleep(0.12)
        mid = page.evaluate(SWAP_STATE)
    else:
        # Nothing animated (instant mode): report the settled state instead.
        first = page.evaluate(SWAP_STATE)
    frames = None
    if first is not None:
        for anim in first['windows'][-1]['anims']:
            keys = anim['frames']
            if keys and (any(f['clipPath'] for f in keys) or any(f['transform'] for f in keys)):
                frames = keys
                break
    return first, frames, mid



def freeze_and_shoot(page, name, at=70):
    """Screenshots a running transition at a fixed time (documentation image)."""
    page.evaluate(
        "(t) => { document.getAnimations().forEach((a) => { try { a.currentTime = t; a.pause(); } catch (e) {} }); }",
        at,
    )
    page.screenshot(path=os.path.join(SHOTS, name))
    page.evaluate("() => { document.getAnimations().forEach((a) => { try { a.play(); } catch (e) {} }); }")


def app_page(browser, name, reduced=False):
    context = browser.new_context(viewport=VIEWPORT, reduced_motion='reduce' if reduced else 'no-preference')
    page = context.new_page()
    page.goto(f'{BASE}/web/?app=../examples/{name}/manifest.json')
    page.wait_for_selector('.app-root > .mb-window')
    return context, page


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
            page = browser.new_page(viewport=VIEWPORT)
            page.on('console', lambda m: console_errors.append(f'{m.type}: {m.text}') if m.type == 'error' else None)
            page.on('pageerror', lambda e: page_errors.append(str(e)))
            page.on('dialog', lambda d: (native_dialogs.append(d.message), d.dismiss()))

            # --- Launcher -----------------------------------------------------------------
            page.goto(BASE + '/web/?app=../examples/counter/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            assert page.locator('.mb-window-title').inner_text() == 'Counter'
            assert_fullscreen(page, 'counter')

            page.locator('.launcher-toggle').click()
            assert page.locator('.demo-links').is_visible()
            link_texts = page.locator('.demo-links a').all_inner_texts()
            for expected in ['Kit', 'Expressive', 'Brand theme', 'Counter', 'Components', 'Navigation & embed',
                             'Alert dialog', 'HTTP time', 'Showcase']:
                assert expected in link_texts, (expected, link_texts)
            assert page.locator('.demo-links a[aria-current="page"]').inner_text() == 'Counter'
            # The bundled icon stylesheet is loaded locally (offline, no CDN).
            sheet_hrefs = page.evaluate("() => [...document.styleSheets].map(s => s.href).filter(Boolean)")
            assert any(href.endswith('/web/icons.css') for href in sheet_hrefs), sheet_hrefs
            assert not any('search3958.github.io' in (href or '') for href in sheet_hrefs), sheet_hrefs
            page.keyboard.press('Escape')
            assert not page.locator('.demo-links').is_visible()

            # --- Counter ------------------------------------------------------------------
            count = page.locator('[data-mb-id="count"]')
            assert count.inner_text() == '0'
            page.evaluate("""() => {
                window.__countEl = document.querySelector('[data-mb-id="count"]');
                window.__plusEl = document.querySelector('[data-mb-id="plus"]');
            }""")
            page.locator('[data-mb-id="plus"]').click()
            page.locator('[data-mb-id="plus"]').click()
            assert count.inner_text() == '2', count.inner_text()
            page.locator('[data-mb-id="minus"]').click()
            assert count.inner_text() == '1', count.inner_text()
            same_count = page.evaluate("""() => document.querySelector('[data-mb-id="count"]') === window.__countEl""")
            same_plus = page.evaluate("""() => document.querySelector('[data-mb-id="plus"]') === window.__plusEl""")
            assert same_count and same_plus, 'DOM nodes were replaced on state update (full rebuild?)'

            # Numeric text rolls: an increase slides up from below, a decrease drops.
            page.wait_for_function("document.querySelectorAll('.mb-text-ghost').length === 0", timeout=3000)
            before_up = count.inner_text()
            page.locator('[data-mb-id="plus"]').click()
            page.wait_for_timeout(30)
            up_ghost = page.evaluate(
                """() => {
                    const ghost = document.querySelector('.mb-text-ghost');
                    if (!ghost) return null;
                    return { text: ghost.textContent, dir: ghost.dataset.mbTextAnim,
                             anims: ghost.getAnimations().length,
                             host: document.activeElement ? null : null };
                }"""
            )
            assert up_ghost is not None, 'a numeric increase should leave an outgoing ghost'
            assert up_ghost['dir'] == 'up', up_ghost
            assert up_ghost['text'] == before_up, up_ghost
            assert count.inner_text() == str(int(before_up) + 1), 'the host text is already the new value'
            page.wait_for_timeout(300)
            assert page.evaluate("document.querySelectorAll('.mb-text-ghost').length") == 0, 'ghost is removed'
            page.wait_for_function("document.querySelectorAll('.mb-text-ghost').length === 0", timeout=3000)
            before_down = count.inner_text()
            page.locator('[data-mb-id="minus"]').click()
            page.wait_for_timeout(30)
            down_ghost = page.evaluate(
                """() => {
                    const ghost = document.querySelector('.mb-text-ghost');
                    return ghost ? { text: ghost.textContent, dir: ghost.dataset.mbTextAnim } : null;
                }"""
            )
            assert down_ghost and down_ghost['dir'] == 'down' and down_ghost['text'] == before_down, down_ghost
            page.wait_for_timeout(300)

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
                'numeric_ghost': {'up': up_ghost['dir'], 'down': down_ghost['dir']},
                'brand': brand_tokens,
            }
            shoot(page, 'counter.png')

            # --- Showcase: show/hide with blur, dialogs, navigation -----------------------
            page.goto(BASE + '/web/?app=../examples/showcase/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            assert page.locator('.mb-window-title').inner_text() == 'Showcase'
            assert_fullscreen(page, 'showcase')
            details = page.locator('[data-mb-id="details"]')
            assert details.is_visible()
            page.locator('[data-mb-id="toggle"]').click()
            page.wait_for_timeout(80)
            mid_hide = details.evaluate('el => el.getBoundingClientRect().height')
            mid_filter = details.evaluate("el => getComputedStyle(el).overflow")
            wait_hidden(page, '[data-mb-id="details"]', True)
            assert not details.is_visible(), 'details should be hidden'
            assert page.locator('[data-mb-id="message"]').inner_text() == 'Details hidden'
            assert 0 < mid_hide, f'show/hide should animate the height (mid height {mid_hide})'
            assert mid_filter == 'hidden', mid_filter
            page.locator('[data-mb-id="toggle"]').click()
            wait_hidden(page, '[data-mb-id="details"]', False)
            page.wait_for_function(
                "() => document.querySelector('[data-mb-id=\"details\"]').getBoundingClientRect().height > 10", timeout=3000)
            assert details.is_visible()
            assert page.locator('[data-mb-id="message"]').inner_text() == 'Details shown'
            logo_ok = page.evaluate(
                "(() => { const img = document.querySelector('[data-mb-component=image]');"
                " return !!img && img.complete && img.naturalWidth > 0; })()"
            )
            assert logo_ok, 'logo image did not load'
            page.locator('[data-mb-id="note"]').fill('hello')

            # UI.alert → in-app modal dialog (never window.alert()), closes on scrim tap.
            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            assert page.locator('.mb-dialog-message').inner_text() == 'Note: hello'
            assert page.locator('.mb-dialog-title').inner_text() == 'Showcase'
            assert page.locator('.mb-dialog').get_attribute('role') == 'alertdialog'
            assert native_dialogs == [], f'browser alert() was used: {native_dialogs}'
            page.wait_for_timeout(250)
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

            # Tapping the backdrop (scrim) dismisses the alert.
            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            page.mouse.click(12, 200)
            page.wait_for_selector('.mb-dialog', state='hidden')
            assert_no_dialog(page)
            assert native_dialogs == []
            shoot(page, 'showcase.png')

            page.locator('[data-mb-id="openSettings"]').click()
            wait_title(page, 'Settings')
            wait_settled(page)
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
                'show_hide': True, 'custom_dialog': True,
                'dialog_closed_with': ['Enter', 'OK button', 'Escape', 'backdrop tap'],
                'native_dialogs': native_dialogs, 'navigation': True,
                'state_persisted': True, 'logo_loaded': logo_ok,
            }

            # --- Components -----------------------------------------------------------------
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

            # Material 2 text fields: a small radius and a bottom line, not a big pill.
            field_style = page.evaluate(
                """() => {
                    const el = document.querySelector('[data-mb-id="name"]');
                    const s = getComputedStyle(el);
                    el.focus();
                    return { radius: s.borderTopLeftRadius, bottom: s.borderBottomWidth,
                             background: s.backgroundColor, caret: s.caretColor };
                }"""
            )
            assert field_style['radius'] in ('4px', '4px 4px 0px 0px'), field_style
            assert px(field_style['bottom']) <= 1, field_style
            page.wait_for_timeout(220)
            focus_shadow = page.evaluate(
                "() => getComputedStyle(document.querySelector('[data-mb-id=\"name\"]')).boxShadow")
            assert 'inset' in focus_shadow, focus_shadow
            assert 'rgb(68, 153, 102)' in focus_shadow, focus_shadow

            page.locator('[data-mb-id="name"]').fill('Ada')
            page.locator('[data-mb-id="name"]').press('Tab')
            wait_text(page, '[data-mb-id="nameEcho"]', 'Name: Ada')
            page.locator('[data-mb-id="bio"]').fill('line one\nline two')
            page.evaluate("() => document.querySelector('[data-mb-id=\"bio\"]').blur()")
            wait_text(page, '[data-mb-id="bioEcho"]', contains='line one')
            page.locator('[data-mb-id="sayHello"]').click()
            assert page.locator('[data-mb-id="greeting"]').inner_text() == 'Hello, Ada!'

            page.locator('[data-mb-id="chip"]').click()
            page.locator('[data-mb-id="chip"]').click()
            assert page.locator('[data-mb-id="badge"]').inner_text() == '2'
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Chip clicked 2 time(s)'

            assert page.locator('[data-mb-id="agree"] .mb-checkbox-box').count() == 1
            page.locator('[data-mb-id="agree"] input').check()
            assert page.locator('[data-mb-id="agree"]').evaluate("el => el.classList.contains('mb-checkbox-on')")
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Agree changed to true'
            assert page.locator('[data-mb-id="selectionSummary"]').inner_text() == 'Selection: agree=true, notify=false'
            # The check mark draws exactly once (CSS transition + WAAPI used to double it).
            check_anims = page.evaluate(
                """() => {
                    const path = document.querySelector('[data-mb-id="agree"] .mb-checkbox-mark path');
                    return { count: path.getAnimations().length,
                             transition: getComputedStyle(path).transitionProperty + ' ' + getComputedStyle(path).transitionDuration };
                }"""
            )
            assert check_anims['count'] == 1, check_anims
            assert 'none' in check_anims['transition'] or '0s' in check_anims['transition'], check_anims
            page.locator('[data-mb-id="notifySwitch"] input').check()
            assert page.locator('[data-mb-id="notifySwitch"]').evaluate("el => el.classList.contains('mb-switch-on')")
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Notify changed to true'
            assert page.locator('[data-mb-id="selectionSummary"]').inner_text() == 'Selection: agree=true, notify=true'
            page.locator('[data-mb-id="size"] input[value="M"]').check()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Size: M'

            assert page.locator('[data-mb-id="fruit"]').evaluate("el => el.tagName.toLowerCase()") == 'div'
            assert page.locator('select').count() == 0, 'native <select> must not be rendered'
            page.locator('[data-mb-id="fruit"]').click()
            page.wait_for_selector('.mb-menu[role="listbox"]')
            menu_items = page.locator('.mb-menu .mb-menu-item').all_inner_texts()
            assert menu_items == ['Apple', 'Banana', 'Cherry'], menu_items
            assert page.locator('[data-mb-id="fruit"]').get_attribute('aria-expanded') == 'true'
            page.locator('.mb-menu .mb-menu-item[data-mb-value="cherry"]').click()
            wait_text(page, '[data-mb-id="fruitEcho"]', 'Fruit: cherry')
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Fruit: cherry'
            assert page.locator('[data-mb-id="fruit"] .mb-select-value').inner_text() == 'Cherry'
            page.wait_for_selector('.mb-menu', state='detached')
            assert page.locator('.mb-menu').count() == 0

            page.evaluate(
                """() => {
                    const el = document.querySelector('[data-mb-id="volume"]');
                    el.value = '70';
                    el.dispatchEvent(new Event('input', { bubbles: true }));
                    el.dispatchEvent(new Event('change', { bubbles: true }));
                }"""
            )
            wait_text(page, '[data-mb-id="volumeText"]', 'Volume: 70')
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Volume: 70'

            page.locator('[data-mb-id="advanceProgress"]').click()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Progress: 25'
            bar_width = page.evaluate("""() => document.querySelector('[data-mb-id="upload"] .mb-progress-bar').style.width""")
            assert bar_width == '25%', bar_width
            spinner_ok = page.evaluate("""() => {
                const el = document.querySelector('[data-mb-id="spinner"]');
                return el.classList.contains('mb-progress-indeterminate') && !!el.querySelector('.mb-progress-spinner');
            }""")
            assert spinner_ok

            extra = page.locator('[data-mb-id="extra"]')
            assert extra.is_visible()
            page.locator('[data-mb-id="toggleExtra"]').click()
            wait_hidden(page, '[data-mb-id="extra"]', True)
            assert not extra.is_visible()
            page.locator('[data-mb-id="toggleExtra"]').click()
            wait_hidden(page, '[data-mb-id="extra"]', False)
            page.wait_for_function(
                "() => document.querySelector('[data-mb-id=\"extra\"]').getBoundingClientRect().height > 5", timeout=3000)
            assert extra.is_visible()

            page.locator('[data-mb-id="cell5"]').click()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Grid cell 5 clicked'
            layout_ok = page.evaluate(
                """() => {
                    const grid = document.querySelector('[data-mb-id="gridDemo"]');
                    const frame = document.querySelector('[data-mb-id="frameDemo"]');
                    const scroll = document.querySelector('[data-mb-id="scrollDemo"]');
                    const divider = document.querySelector('[data-mb-component="divider"]');
                    const card = document.querySelector('.mb-card');
                    return {
                        gridCols: getComputedStyle(grid).gridTemplateColumns.split(' ').length,
                        frameChildren: frame.children.length,
                        scrollOverflow: getComputedStyle(scroll).overflowY,
                        scrollScrollable: scroll.scrollHeight > scroll.clientHeight,
                        dividerHeight: divider.getBoundingClientRect().height,
                        cardBorder: getComputedStyle(card).borderTopWidth,
                        cardRadius: getComputedStyle(card).borderTopLeftRadius,
                    };
                }"""
            )
            assert layout_ok['gridCols'] == 3, layout_ok
            assert layout_ok['frameChildren'] == 2, layout_ok
            assert layout_ok['scrollOverflow'] == 'auto' and layout_ok['scrollScrollable'], layout_ok
            assert 0 < layout_ok['dividerHeight'] <= 2, layout_ok
            assert px(layout_ok['cardBorder']) == 0, layout_ok
            assert layout_ok['cardRadius'] == '20px', layout_ok

            # No ripple anywhere: the effect was removed from the design system.
            assert page.evaluate("document.querySelectorAll('.mb-ripple').length") == 0
            page.evaluate("document.querySelector('.mb-window-content').scrollTop = 0")
            page.evaluate("""() => document.querySelector('[data-mb-id="agree"]').scrollIntoView({block: 'center'})""")
            page.evaluate("""() => document.querySelector('[data-mb-id="agree"]').scrollIntoView({block: 'center'})""")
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
                'field_style': field_style,
                'card_style': {'border': layout_ok['cardBorder'], 'radius': layout_ok['cardRadius']},
                'checkbox_animations': check_anims,
            }

            # --- Alert dialog example (queued alerts) --------------------------------------
            page.goto(BASE + '/web/?app=../examples/dialog/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Alert Dialog')
            assert page.locator('[data-mb-id="message"]').input_value() == 'Hello from mosaicboard'
            page.locator('[data-mb-id="showAlert"]').click()
            page.wait_for_selector('.mb-dialog')
            assert page.locator('.mb-dialog-title').inner_text() == 'Alert Dialog'
            assert page.locator('.mb-dialog-message').inner_text() == 'Hello from mosaicboard'
            assert native_dialogs == [], f'browser alert() was used: {native_dialogs}'
            page.wait_for_timeout(250)
            shoot(page, 'dialog.png')
            page.locator('[data-mb-dialog-ok]').click()
            page.wait_for_selector('.mb-dialog', state='hidden')

            page.locator('[data-mb-id="showQueued"]').click()
            page.wait_for_selector('.mb-dialog')
            assert page.locator('.mb-dialog-message').inner_text() == 'First alert'
            page.keyboard.press('Enter')
            page.wait_for_function("document.querySelector('.mb-dialog-message')?.textContent === 'Second alert'")
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-dialog', state='hidden')
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Two alerts queued'
            results['dialog'] = {'native_dialogs': native_dialogs, 'queued': ['First alert', 'Second alert']}

            # --- Navigation + embed --------------------------------------------------------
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
            page.evaluate("() => { window.__oldWidgetInc = document.querySelector('[data-mb-id=\"widgetInc\"]'); }")
            shoot(page, 'navigation.png')

            page.locator('[data-mb-id="openDetails"]').click()
            wait_title(page, 'Details')
            page.wait_for_function("() => document.querySelector('[data-mb-component=\"embed\"]') === null")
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

            assert page.locator('[data-mb-id="widgetCount"]').inner_text() == '2'
            assert page.locator('[data-mb-id="mainNote"]').input_value() == 'from main'
            new_widget_inc = page.locator('[data-mb-id="widgetInc"]')
            assert new_widget_inc.count() == 1
            new_widget_inc.click()
            assert page.locator('[data-mb-id="mainWidgetCount"]').inner_text() == '3'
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

            # --- HTTP time ----------------------------------------------------------------
            page.goto(BASE + '/web/?app=../examples/http-time/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'HTTP Time')
            page.locator('[data-mb-id="fetchLocal"]').click()
            page.wait_for_function(
                "() => document.querySelector('[data-mb-id=\"status\"]').textContent.startsWith('OK from Local test API')",
                timeout=5000,
            )
            local_result = page.locator('[data-mb-id="result"]').inner_text()
            assert re.match(r'^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2} \(Asia/Tokyo\)$', local_result), local_result
            shoot(page, 'http-time-local.png')
            results['http_local'] = {
                'status': page.locator('[data-mb-id="status"]').inner_text(),
                'result': local_result,
            }
            if not SKIP_PUBLIC_HTTP:
                page.locator('[data-mb-id="fetchPublic"]').click()
                page.wait_for_function(
                    "() => document.querySelector('[data-mb-id=\"status\"]').textContent !== 'Loading public time API...'",
                    timeout=20000,
                )
                results['http_public'] = {
                    'status': page.locator('[data-mb-id="status"]').inner_text(),
                    'result': page.locator('[data-mb-id="result"]').inner_text(),
                }
                shoot(page, 'http-time.png')
            else:
                results['http_public'] = {'skipped': True}

            # --- Error demos --------------------------------------------------------------
            page.goto(BASE + '/web/?app=../examples/errors/parse-error/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            parse_text = page.locator('.mb-error-panel').inner_text()
            assert 'UI_PARSE_ERROR' in parse_text
            assert 'app/main.ui:3:40' in parse_text, parse_text
            results['parse_error'] = parse_text
            shoot(page, 'error-parse.png')

            page.goto(BASE + '/web/?app=../examples/errors/undefined-handler/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            handler_text = page.locator('.mb-error-panel').inner_text()
            assert 'UI_EVENT_HANDLER_NOT_FOUND' in handler_text
            results['undefined_handler'] = handler_text
            shoot(page, 'error-handler.png')

            page.goto(BASE + '/web/?app=../examples/errors/runtime-error/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            page.locator('[data-mb-id="explode"]').click()
            page.wait_for_selector('.mb-error-panel')
            runtime_text = page.locator('.mb-error-panel').inner_text()
            assert 'UI_ELEMENT_NOT_FOUND' in runtime_text, runtime_text
            results['runtime_error'] = runtime_text
            shoot(page, 'error-runtime.png')

            page.goto(BASE + '/web/?app=../examples/does-not-exist/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            results['missing_manifest'] = page.locator('.mb-error-panel').inner_text()

            # --- Expressive: smooth transition, tabs, list, sheet-free widgets ------------
            page.goto(BASE + '/web/?app=../examples/expressive/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Expressive')
            assert_fullscreen(page, 'expressive')
            expressive_brand = brand(page)
            assert expressive_brand['primary'] == '#449966', expressive_brand

            expressive_tags = set(page.evaluate(
                "() => [...document.querySelectorAll('[data-mb-component]')].map(e => e.getAttribute('data-mb-component'))"
            ))
            for required in ['list', 'list-item', 'accordion', 'accordion-item', 'sidebar', 'fab', 'fab-action',
                             'tabs', 'tab', 'select', 'checkbox', 'switch', 'radio', 'radio-group', 'card', 'image']:
                assert required in expressive_tags, f'missing <{required}> (have: {sorted(expressive_tags)})'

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
            assert photo['radius'] == '20px', photo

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

            # Tabs: no hover fill, indicator slides.
            page.locator('.mb-tab', has_text='Overview').hover()
            page.wait_for_timeout(200)
            tab_hover = page.evaluate(
                "(() => { const t = document.querySelector('.mb-tab'); const s = getComputedStyle(t);"
                " return { bg: s.backgroundColor, color: s.color }; })()"
            )
            assert tab_hover['bg'] in ('rgba(0, 0, 0, 0)', 'transparent'), tab_hover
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
            page.evaluate("document.querySelector('.mb-window-content').scrollTop = 0")
            page.wait_for_timeout(350)
            shoot(page, 'expressive-motion.png')
            results['tabs'] = {'indicator': [indicator_before, indicator_mid, indicator_after], 'hover': tab_hover}

            # List rows
            page.locator('.mb-tab', has_text='Overview').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="listStarred"]').click()
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Starred'
            list_layout = page.evaluate(
                """() => {
                    const list = document.querySelector('[data-mb-id="inboxList"]');
                    const items = [...list.querySelectorAll('.mb-list-item')];
                    const gaps = items.slice(1).map((item, index) => {
                        const prev = items[index].getBoundingClientRect();
                        return Math.round(item.getBoundingClientRect().top - prev.bottom);
                    });
                    return { radius: getComputedStyle(list).borderTopLeftRadius,
                             border: getComputedStyle(list).borderTopWidth, gaps: gaps };
                }"""
            )
            assert list_layout['radius'] == '16px', list_layout
            assert px(list_layout['border']) == 0, list_layout
            assert all(abs(g) <= 1 for g in list_layout['gaps']), list_layout
            results['list'] = {'layout': list_layout}

            # Accordion: height + blur
            first_body = page.locator('.mb-accordion-body').first
            assert first_body.evaluate('el => el.hidden') is True
            page.locator('.mb-accordion-header').first.click()
            page.wait_for_timeout(90)
            acc_mid = first_body.evaluate('el => el.getBoundingClientRect().height')
            page.wait_for_function(
                "() => document.querySelectorAll('.mb-accordion-header')[0].getAttribute('aria-expanded') === 'true'")
            page.wait_for_timeout(350)
            acc_after = first_body.evaluate('el => el.getBoundingClientRect().height')
            assert 0 < acc_mid < acc_after, (acc_mid, acc_after)
            shoot(page, 'expressive-accordion.png')
            page.locator('.mb-accordion-header').first.click()
            page.wait_for_function("() => document.querySelectorAll('.mb-accordion-body')[0].hidden === true", timeout=3000)
            results['accordion'] = {'mid_height': acc_mid, 'open_height': acc_after}

            # --- Smooth transition: crop from the pressed rectangle ----------------------
            origin_button = rect_of(page, '[data-mb-id="openDetailsFromCard"]')
            swap, frames, mid_state = capture_swap(page, lambda: page.locator('[data-mb-id="openDetailsFromCard"]').click())
            assert frames is not None, 'no clip-path transition ran'
            first_inset = inset_values(frames[0]['clipPath'])
            assert len(first_inset) == 4, frames[0]
            vw, vh = VIEWPORT['width'], VIEWPORT['height']
            expected = [origin_button['y'], vw - (origin_button['x'] + origin_button['w']),
                        vh - (origin_button['y'] + origin_button['h']), origin_button['x']]
            for (value, _unit), want in zip(first_inset, expected):
                assert abs(value - want) <= 2, (first_inset, expected)
            assert all(u == 'px' for _v, u in first_inset), first_inset
            last_inset = inset_values(frames[-1]['clipPath'])
            assert [v for v, _u in last_inset] == [0, 0, 0, 0], frames[-1]
            assert swap is not None and len(swap['windows']) == 2, 'both screens stay visible during the transition'
            assert [w['title'] for w in swap['windows']] == ['Expressive', 'Details'], [w['title'] for w in swap['windows']]
            scrim_state = (mid_state or swap)['scrim']
            assert scrim_state is not None and 'blur' in (scrim_state['backdrop'] or ''), scrim_state
            assert scrim_state['opacity'] > 0, scrim_state
            # Capture the transition at a fixed moment (both screens on stage).
            freeze_and_shoot(page, 'expressive-transition.png')
            wait_title(page, 'Details')
            assert_fullscreen(page, 'expressive-details')
            assert brand(page)['primary'] == '#3A6DF0'
            shoot(page, 'expressive-details.png')
            results['transition_smooth'] = {'origin': origin_button, 'first': first_inset,
                                           'last': last_inset, 'scrim': scrim_state}

            # Reverse: the outgoing screen crops back into the origin rectangle.
            back_swap, back_frames, _ = capture_swap(page, lambda: page.locator('.mb-window-back').click())
            assert back_frames is not None, 'no reverse transition ran'
            back_inset = inset_values(back_frames[-1]['clipPath'])
            for (value, _u), want in zip(back_inset, expected):
                assert abs(value - want) <= 2, (back_inset, expected)
            assert back_swap['scrim'] is not None and back_swap['scrim']['opacity'] > 0, back_swap['scrim']
            wait_title(page, 'Expressive')
            wait_settled(page)
            assert brand(page)['primary'] == '#449966'
            results['transition_smooth_back'] = {'last': back_inset, 'windows': len(back_swap['windows'])}

            # From a list row: the crop starts at the row, not the whole list.
            page.locator('.mb-tab', has_text='Motion').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="motionListItem"]').scroll_into_view_if_needed()
            page.wait_for_timeout(150)
            origin_item = rect_of(page, '[data-mb-id="motionListItem"]')
            _, item_frames, _ = capture_swap(page, lambda: page.locator('[data-mb-id="motionListItem"]').click())
            assert item_frames is not None
            item_first = inset_values(item_frames[0]['clipPath'])
            assert abs(item_first[0][0] - origin_item['y']) <= 2, (item_first, origin_item)
            assert abs(item_first[3][0] - origin_item['x']) <= 2, (item_first, origin_item)
            assert origin_item['h'] < 100, 'the list row, not the whole list, is the origin'
            wait_title(page, 'Details')
            wait_settled(page)
            page.locator('[data-mb-id="goBack"]').click()
            wait_title(page, 'Expressive')
            wait_settled(page)

            # Sidebar
            page.locator('.mb-tab', has_text='Controls').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="openMenu"]').click()
            page.wait_for_timeout(90)
            sidebar_mid = page.evaluate(
                "() => Math.round(document.querySelector('.mb-sidebar-panel').getBoundingClientRect().x)")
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
            assert sidebar_mid < 0, f'sidebar should slide in (mid x {sidebar_mid})'
            shoot(page, 'expressive-sidebar.png')
            page.keyboard.press('Escape')
            page.wait_for_timeout(420)
            sidebar_closed = page.evaluate(
                """() => {
                    const panel = document.querySelector('.mb-sidebar-panel');
                    const scrim = document.querySelector('.mb-sidebar-scrim');
                    return { x: Math.round(panel.getBoundingClientRect().x), scrim: Number(getComputedStyle(scrim).opacity) };
                }"""
            )
            assert sidebar_closed['x'] < 0 and sidebar_closed['scrim'] < 0.1, sidebar_closed
            results['sidebar'] = {'mid_x': sidebar_mid, 'open': sidebar_open, 'closed': sidebar_closed}

            # FAB
            page.locator('.mb-fab').click()
            page.wait_for_timeout(90)
            fab_stagger = page.evaluate("() => document.querySelector('.mb-fab-actions').getAnimations({subtree: true}).length")
            page.wait_for_timeout(360)
            fab_open = page.evaluate(
                """() => {
                    const host = document.querySelector('.mb-fab-host');
                    const actions = host.querySelector('.mb-fab-actions');
                    return { open: host.dataset.open, hidden: actions.hidden,
                             count: actions.querySelectorAll('.mb-fab-action').length };
                }"""
            )
            assert fab_open['open'] == 'true' and fab_open['hidden'] is False, fab_open
            assert fab_open['count'] == 3, fab_open
            assert fab_stagger >= 2, f'actions should animate out (got {fab_stagger})'
            shoot(page, 'expressive-fab.png')
            page.locator('.mb-fab-action', has_text='Say hello').click()
            page.wait_for_timeout(300)
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Hello from the FAB'
            results['fab'] = {'open': fab_open, 'stagger_animations': fab_stagger}

            # Select menu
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
                             selected: menu.querySelector('.mb-menu-item-selected')?.textContent };
                }"""
            )
            assert menu_state['items'] == 4 and menu_state['expanded'] == 'true', menu_state
            assert menu_state['selected'] == 'Most recent', menu_state
            page.wait_for_timeout(260)
            shoot(page, 'expressive-select.png')
            page.keyboard.press('ArrowDown')
            page.keyboard.press('Enter')
            page.wait_for_timeout(250)
            assert page.locator('[data-mb-id="sort"] .mb-select-value').inner_text() == 'Alphabetical'
            page.wait_for_selector('.mb-menu', state='detached')
            results['select'] = menu_state

            # Controls: switch knob glides, radio, checkbox
            page.locator('[data-mb-id="agree"]').scroll_into_view_if_needed()
            page.locator('[data-mb-id="agree"] input').check()
            page.wait_for_timeout(60)
            checkbox_state = page.evaluate(
                """() => {
                    const el = document.querySelector('[data-mb-id="agree"]');
                    const path = el.querySelector('.mb-checkbox-mark path');
                    return { on: el.classList.contains('mb-checkbox-on'), dash: path.style.strokeDashoffset,
                             animations: path.getAnimations().length };
                }"""
            )
            assert checkbox_state['on'] and checkbox_state['animations'] == 1, checkbox_state
            page.locator('[data-mb-id="notify"] input').check()
            page.wait_for_timeout(80)
            switch_mid = page.evaluate(
                """() => {
                    const h = document.querySelector('[data-mb-id="notify"] .mb-switch-handle');
                    const track = h.parentElement.getBoundingClientRect();
                    const box = h.getBoundingClientRect();
                    return { x: box.x - track.x, w: box.width, transition: getComputedStyle(h).transitionProperty };
                }"""
            )
            page.wait_for_timeout(400)
            switch_end = page.evaluate(
                """() => {
                    const h = document.querySelector('[data-mb-id="notify"] .mb-switch-handle');
                    const track = h.parentElement.getBoundingClientRect();
                    const box = h.getBoundingClientRect();
                    return { x: box.x - track.x, w: box.width };
                }"""
            )
            assert 'transform' in switch_mid['transition'] and 'width' in switch_mid['transition'], switch_mid
            assert 0 < switch_mid['x'] < switch_end['x'], (switch_mid, switch_end)
            page.locator('[data-mb-id="size"] input[value="L"]').check()
            page.wait_for_timeout(250)
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Size: L'
            page.wait_for_timeout(200)
            page.evaluate("[...document.querySelectorAll('.mb-tab')][2].scrollIntoView({block:'center'})")
            page.wait_for_timeout(200)
            shoot(page, 'expressive-controls.png')
            results['controls'] = {'checkbox': checkbox_state, 'switch': {'mid': switch_mid, 'end': switch_end}}

            # Show / hide from Wren
            page.locator('.mb-tab', has_text='Motion').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="toggleExtra"]').scroll_into_view_if_needed()
            page.locator('[data-mb-id="toggleExtra"]').click()
            page.wait_for_timeout(90)
            hide_mid = page.locator('[data-mb-id="extraPanel"]').evaluate('el => el.getBoundingClientRect().height')
            wait_hidden(page, '[data-mb-id="extraPanel"]', True)
            assert 0 < hide_mid, hide_mid
            page.locator('[data-mb-id="toggleExtra"]').click()
            page.wait_for_timeout(90)
            show_mid = page.locator('[data-mb-id="extraPanel"]').evaluate('el => el.getBoundingClientRect().height')
            wait_hidden(page, '[data-mb-id="extraPanel"]', False)
            page.wait_for_timeout(300)
            show_after = page.locator('[data-mb-id="extraPanel"]').evaluate('el => el.getBoundingClientRect().height')
            assert 0 < show_mid < show_after, (show_mid, show_after)
            results['show_hide'] = {'collapse_mid': hide_mid, 'expand_mid': show_mid, 'expanded': show_after}

            # --- Brand theme ---------------------------------------------------------------
            page.goto(BASE + '/web/?app=../examples/brand-theme/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Brand theme')
            assert_fullscreen(page, 'brand-theme')
            theme = brand(page)
            assert theme['primary'] == '#B24A00', theme
            button_bg = page.evaluate("getComputedStyle(document.querySelector('[data-mb-id=\\\"brandAction\\\"]')).backgroundColor")
            assert button_bg == 'rgb(178, 74, 0)', button_bg
            page.locator('[data-mb-id="brandCheck"] input').check()
            page.wait_for_timeout(250)
            assert page.locator('[data-mb-id="brandStatus"]').inner_text() == 'Checkbox: true'
            page.locator('.mb-fab').click()
            page.wait_for_timeout(300)
            assert page.locator('[data-mb-id="brandStatus"]').inner_text() == 'FAB pressed'
            shoot(page, 'brand-theme.png')
            results['brand_theme'] = {'primary': theme['primary'], 'button_bg': button_bg}

            # --- Kit: the new component set -----------------------------------------------
            page.goto(BASE + '/web/?app=../examples/kit/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Kit')
            assert_fullscreen(page, 'kit')

            kit_tags = set(page.evaluate(
                "() => [...document.querySelectorAll('[data-mb-component]')].map(e => e.getAttribute('data-mb-component'))"
            ))
            for required in ['toolbar', 'button-group', 'icon', 'bottom-nav', 'bottom-nav-item', 'bottom-sheet',
                             'chat-bubble', 'list', 'list-item', 'input', 'textarea', 'button', 'chip']:
                assert required in kit_tags, f'missing <{required}> (have: {sorted(kit_tags)})'

            # Bundled icons: real mask artwork, no network request for them.
            icon_state = page.evaluate(
                """() => {
                    const icons = [...document.querySelectorAll('[data-mb-component="icon"]')];
                    const first = icons[0];
                    const cs = getComputedStyle(first);
                    return { count: icons.length, mask: cs.maskImage || cs.webkitMaskImage || '',
                             width: first.getBoundingClientRect().width,
                             inlineButtons: [...document.querySelectorAll('.mb-button .mb-symbol')].length };
                }"""
            )
            assert icon_state['count'] >= 6, icon_state
            assert 'data:image/svg+xml' in icon_state['mask'], icon_state['mask'][:80]
            assert icon_state['width'] >= 20, icon_state
            assert icon_state['inlineButtons'] >= 8, icon_state

            # Button sizes ladder, selection and disabled state.
            sizes = page.evaluate(
                """() => {
                    const h = (id) => Math.round(document.querySelector(`[data-mb-id="${id}"]`).getBoundingClientRect().height);
                    const sel = document.querySelector('[data-mb-id="btnSelected"]');
                    const dis = document.querySelector('[data-mb-id="btnDisabled"]');
                    const iconOnly = document.querySelector('[data-mb-id="increment"]');
                    return { xs: h('btnXs'), s: h('btnSmall'), m: h('btnRun'), l: h('btnLarge'), xl: h('btnSelected'),
                             selected: sel.getAttribute('aria-pressed'), selectedBg: getComputedStyle(sel).backgroundColor,
                             disabled: dis.disabled, disabledOpacity: getComputedStyle(dis).opacity,
                             iconOnlyLabel: iconOnly.getAttribute('aria-label'),
                             iconOnlyWidth: Math.round(iconOnly.getBoundingClientRect().width) };
                }"""
            )
            assert sizes['xs'] == 32 and sizes['s'] == 40 and sizes['m'] == 48 and sizes['l'] == 56 and sizes['xl'] == 64, sizes
            assert sizes['selected'] == 'true', sizes
            assert sizes['disabled'] is True and float(sizes['disabledOpacity']) < 0.5, sizes
            assert sizes['iconOnlyLabel'] == 'add' and sizes['iconOnlyWidth'] == 40, sizes

            # Bottom navigation: pinned under the content, selects and navigates.
            nav_state = page.evaluate(
                """() => {
                    const nav = document.querySelector('.mb-window-nav');
                    const win = document.querySelector('.app-root > .mb-window');
                    const content = document.querySelector('.mb-window-content');
                    return { items: nav.querySelectorAll('.mb-bottom-nav-item').length,
                             navBottom: Math.round(nav.getBoundingClientRect().bottom),
                             winBottom: Math.round(win.getBoundingClientRect().bottom),
                             contentBottom: Math.round(content.getBoundingClientRect().bottom) };
                }"""
            )
            assert nav_state['items'] == 3, nav_state
            assert abs(nav_state['navBottom'] - nav_state['winBottom']) <= 1, nav_state
            assert nav_state['contentBottom'] <= nav_state['navBottom'], nav_state
            page.locator('[data-mb-id="navHome"]').click()
            page.wait_for_timeout(250)
            home_selected = page.evaluate(
                "document.querySelector('[data-mb-id=\\\"navHome\\\"]').getAttribute('aria-selected')")
            assert home_selected == 'true', home_selected

            # Chat bubbles: sent to the right, received to the left.
            chat_state = page.evaluate(
                """() => {
                    const rows = [...document.querySelectorAll('.mb-chat-row')];
                    const win = document.querySelector('.mb-window-content').getBoundingClientRect();
                    return rows.map((row) => {
                        const bubble = row.querySelector('.mb-chat-bubble');
                        const box = bubble.getBoundingClientRect();
                        return { sent: row.classList.contains('mb-chat-row-sent'),
                                 left: Math.round(box.x - win.x), right: Math.round(win.right - box.right),
                                 time: bubble.querySelector('.mb-chat-time')?.textContent ?? null };
                    });
                }"""
            )
            sent_rows = [row for row in chat_state if row['sent']]
            received_rows = [row for row in chat_state if not row['sent']]
            assert len(sent_rows) == 2 and len(received_rows) == 2, chat_state
            assert all(row['right'] < row['left'] for row in sent_rows), chat_state
            assert all(row['left'] < row['right'] for row in received_rows), chat_state
            assert all(row['time'] for row in chat_state), chat_state
            page.locator('[data-mb-id="sendReply"]').click()
            page.wait_for_timeout(250)
            reply_text = page.locator('[data-mb-id="reply"] .mb-chat-text').inner_text()
            assert reply_text == 'Reply 1', reply_text

            page.evaluate("() => { document.querySelector('.mb-window-content').scrollTop = 0; }")
            page.wait_for_timeout(320)
            shoot(page, 'kit.png')

            # Counter numeric roll (up then down) and no ripple
            page.wait_for_function("document.querySelectorAll('.mb-text-ghost').length === 0", timeout=3000)
            page.locator('[data-mb-id="increment"]').click()
            page.wait_for_timeout(30)
            kit_up = page.evaluate("(() => { const g = document.querySelector('.mb-text-ghost'); return g ? {dir: g.dataset.mbTextAnim, text: g.textContent} : null })()")
            assert kit_up and kit_up['dir'] == 'up', kit_up
            assert page.locator('[data-mb-id="counter"]').inner_text() == '1'
            page.wait_for_timeout(300)
            page.wait_for_function("document.querySelectorAll('.mb-text-ghost').length === 0", timeout=3000)
            page.locator('[data-mb-id="decrement"]').click()
            page.wait_for_timeout(30)
            kit_down = page.evaluate("(() => { const g = document.querySelector('.mb-text-ghost'); return g ? {dir: g.dataset.mbTextAnim, text: g.textContent} : null })()")
            assert kit_down and kit_down['dir'] == 'down', kit_down
            assert page.locator('[data-mb-id="counter"]').inner_text() == '0'
            page.wait_for_timeout(300)
            assert page.evaluate("document.querySelectorAll('.mb-ripple').length") == 0

            # Sortable: pointer drag moves a row, keyboard moves it back.
            queue = page.locator('[data-mb-id="queue"]')
            rows = queue.locator('.mb-list-item')
            assert rows.count() == 4
            assert page.locator('[data-mb-id="orderText"]').inner_text() == 'Order: design,budget,launch,inbox'
            first_box = rows.nth(0).bounding_box()
            target_box = rows.nth(2).bounding_box()
            page.mouse.move(first_box['x'] + 60, first_box['y'] + first_box['height'] / 2)
            page.mouse.down()
            page.mouse.move(first_box['x'] + 60, target_box['y'] + target_box['height'] * 0.8, steps=10)
            page.mouse.up()
            page.wait_for_timeout(250)
            drag_order = page.locator('[data-mb-id="orderText"]').inner_text()
            assert drag_order == 'Order: budget,launch,design,inbox', drag_order
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Reordered'
            page.evaluate("document.querySelector('[data-mb-id=\"queue\"] .mb-list-item:nth-child(3)').focus()")
            page.keyboard.press('Alt+ArrowUp')
            page.wait_for_timeout(250)
            keyboard_order = page.locator('[data-mb-id="orderText"]').inner_text()
            assert keyboard_order == 'Order: budget,design,launch,inbox', keyboard_order
            shoot(page, 'kit-sortable.png')

            # Bottom sheet: slides up (emphasized), closes on Escape and on a scrim
            # tap with the soft closing easing.
            sheet_closed_ease = page.evaluate(
                "() => getComputedStyle(document.querySelector('.mb-sheet-panel')).transitionTimingFunction")
            assert 'cubic-bezier(1, 0, 0.52, 0.94)' in sheet_closed_ease, sheet_closed_ease
            page.locator('[data-mb-id="openSheet"]').click()
            page.wait_for_timeout(70)
            sheet_mid = page.evaluate(
                "() => Math.round(document.querySelector('.mb-sheet-panel').getBoundingClientRect().y)")
            page.wait_for_timeout(450)
            sheet_open = page.evaluate(
                """() => {
                    const sheet = document.querySelector('.mb-bottom-sheet');
                    const panel = sheet.querySelector('.mb-sheet-panel');
                    const scrim = sheet.querySelector('.mb-sheet-scrim');
                    const closeEase = getComputedStyle(panel).transitionTimingFunction;
                    return { open: sheet.dataset.open, aria: panel.getAttribute('aria-hidden'),
                             inert: panel.inert, y: Math.round(panel.getBoundingClientRect().y),
                             h: Math.round(panel.getBoundingClientRect().height),
                             scrim: Number(getComputedStyle(scrim).opacity), ease: closeEase,
                             status: document.querySelector('[data-mb-id="status"]').textContent };
                }"""
            )
            assert sheet_open['open'] == 'true' and sheet_open['aria'] == 'false' and sheet_open['inert'] is False, sheet_open
            assert sheet_open['h'] > 150 and sheet_open['scrim'] > 0.9, sheet_open
            assert sheet_mid > sheet_open['y'], 'the sheet slides up from below'
            assert 'cubic-bezier(0.05, 0.7, 0.1, 1)' in sheet_open['ease'], sheet_open['ease']
            shoot(page, 'kit-sheet.png')
            page.keyboard.press('Escape')
            page.wait_for_timeout(450)
            assert page.evaluate("document.querySelector('.mb-bottom-sheet').dataset.open") == 'false'
            page.locator('[data-mb-id="openSheet"]').click()
            page.wait_for_timeout(450)
            page.locator('.mb-sheet-scrim').click(position={'x': 6, 'y': 6})
            page.wait_for_timeout(450)
            assert page.evaluate("document.querySelector('.mb-bottom-sheet').dataset.open") == 'false'
            page.locator('[data-mb-id="openSheet"]').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="closeSheet"]').click()
            page.wait_for_timeout(450)
            assert page.evaluate("document.querySelector('.mb-bottom-sheet').dataset.open") == 'false'
            results['bottom_sheet'] = {'mid_y': sheet_mid, 'open': sheet_open}

            # Toast: grows + de-blurs, has an action, runs its handler, auto-dismisses.
            page.locator('[data-mb-id="toastAction"]').click()
            page.wait_for_timeout(40)
            toast_mid = page.evaluate(
                """() => {
                    const t = document.querySelector('.mb-toast');
                    if (!t) return null;
                    const cs = getComputedStyle(t);
                    return { text: t.querySelector('.mb-toast-message').textContent,
                             action: t.querySelector('.mb-toast-action')?.textContent ?? null,
                             anims: t.getAnimations().length, filter: cs.filter, opacity: cs.opacity };
                }"""
            )
            assert toast_mid is not None, 'the toast did not appear'
            assert toast_mid['text'] == 'Message archived' and toast_mid['action'] == 'Undo', toast_mid
            assert toast_mid['anims'] >= 1 and 'blur' in toast_mid['filter'], toast_mid
            page.wait_for_timeout(300)
            shoot(page, 'kit-toast.png')
            page.locator('[data-mb-toast-action]').click()
            page.wait_for_timeout(500)
            assert page.evaluate("document.querySelectorAll('.mb-toast').length") == 0
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Archive undone'
            page.locator('[data-mb-id="toolbarSearch"]').click()
            page.wait_for_timeout(120)
            assert page.evaluate("document.querySelector('.mb-toast .mb-toast-message').textContent") == 'Search is offline in this demo'
            page.wait_for_timeout(4200)
            assert page.evaluate("document.querySelectorAll('.mb-toast').length") == 0, 'the toast auto-dismisses'
            results['toast'] = {'mid': toast_mid, 'action_label': 'Undo', 'auto_dismiss_ms': 4200}

            # Storage: save, reload, restore; keys stay inside the app namespace.
            page.locator('[data-mb-id="note"]').fill('persist me')
            page.locator('[data-mb-id="saveNote"]').click()
            page.wait_for_timeout(200)
            keys = page.evaluate("() => Object.keys(localStorage)")
            assert keys == ['mosaicboard:kit:note'], keys
            assert page.locator('[data-mb-id="storageText"]').inner_text() == 'Stored: persist me'
            page.reload()
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Kit')
            assert page.locator('[data-mb-id="note"]').input_value() == 'persist me', 'storage survives a reload'
            assert page.locator('[data-mb-id="storageText"]').inner_text() == 'Stored: persist me'
            page.evaluate("openApp = null")
            results['storage'] = {'keys': keys, 'restored': page.locator('[data-mb-id="note"]').input_value()}

            # Smooth caret: opt-in field, native caret hidden, proxy follows typing,
            # steps aside during IME composition.
            caret_state = page.evaluate(
                """() => {
                    const smooth = document.querySelector('.mb-caret-host .mb-textarea');
                    const native = document.querySelector('.mb-input');
                    const caret = document.querySelector('.mb-caret');
                    return { host: !!document.querySelector('.mb-caret-host'), caret: !!caret,
                             caretColor: smooth ? getComputedStyle(smooth).caretColor : null,
                             nativeCaret: native ? getComputedStyle(native).caretColor : null,
                             transition: caret ? getComputedStyle(caret).transitionProperty : null };
                }"""
            )
            assert caret_state['host'] and caret_state['caret'], caret_state
            assert caret_state['caretColor'] in ('rgba(0, 0, 0, 0)', 'transparent'), caret_state
            assert caret_state['nativeCaret'] != 'rgba(0, 0, 0, 0)', caret_state
            assert 'transform' in caret_state['transition'], caret_state
            page.locator('[data-mb-id="draft"]').click()
            page.locator('[data-mb-id="draft"]').type('あい')
            page.wait_for_timeout(120)
            caret_pos = page.evaluate(
                "(() => { const c = document.querySelector('.mb-caret'); return { opacity: getComputedStyle(c).opacity, transform: c.style.transform }; })()")
            assert caret_pos['opacity'] == '1', caret_pos
            assert 'translate3d' in caret_pos['transform'], caret_pos
            page.evaluate(
                """() => {
                    const field = document.querySelector('[data-mb-id="draft"]');
                    field.dispatchEvent(new CompositionEvent('compositionstart', { bubbles: true, data: 'あ' }));
                }"""
            )
            page.wait_for_timeout(200)
            composing = page.evaluate(
                """() => {
                    const field = document.querySelector('[data-mb-id="draft"]');
                    const caret = document.querySelector('.mb-caret');
                    return { opacity: getComputedStyle(caret).opacity, native: getComputedStyle(field).caretColor };
                }"""
            )
            assert float(composing['opacity']) < 0.1, composing
            assert composing['native'] != 'rgba(0, 0, 0, 0)', composing
            page.evaluate(
                """() => {
                    const field = document.querySelector('[data-mb-id="draft"]');
                    field.dispatchEvent(new CompositionEvent('compositionend', { bubbles: true, data: 'あい' }));
                }"""
            )
            page.wait_for_timeout(220)
            after_compose = page.evaluate(
                """() => {
                    const field = document.querySelector('[data-mb-id="draft"]');
                    return { caret: getComputedStyle(document.querySelector('.mb-caret')).opacity,
                             native: getComputedStyle(field).caretColor, value: field.value };
                }"""
            )
            assert after_compose['caret'] == '1' and after_compose['native'] in ('rgba(0, 0, 0, 0)', 'transparent'), after_compose
            assert after_compose['value'] == 'あい', after_compose
            results['caret'] = {'initial': caret_state, 'pos': caret_pos, 'composing': composing, 'after': after_compose}

            # Alert: grows from the pressed button, its label blurs away.
            page.evaluate("document.querySelector('[data-mb-id=\"alertHere\"]').scrollIntoView({block: 'center'})")
            page.wait_for_timeout(200)
            alert_origin = rect_of(page, '[data-mb-id="alertHere"]')
            page.locator('[data-mb-id="alertHere"]').click()
            page.wait_for_timeout(90)
            alert_mid = page.evaluate(
                """() => {
                    const dialog = document.querySelector('.mb-dialog');
                    const label = document.querySelector('[data-mb-id="alertHere"] .mb-label');
                    const anim = dialog ? dialog.getAnimations()[0] : null;
                    return { clip: dialog ? getComputedStyle(dialog).clipPath : null,
                             frames: anim ? anim.effect.getKeyframes().map(f => f.clipPath) : null,
                             labelFilter: label ? getComputedStyle(label).filter : null,
                             labelOpacity: label ? Number(getComputedStyle(label).opacity) : null };
                }"""
            )
            assert alert_mid['frames'] is not None, 'the alert did not animate'
            first_alert_inset = inset_values(str(alert_mid['frames'][0]))
            assert abs(first_alert_inset[0][0] - alert_origin['y']) <= 45, (first_alert_inset, alert_origin)
            assert abs(first_alert_inset[3][0] - alert_origin['x']) <= 45, (first_alert_inset, alert_origin)
            assert 'blur' in (alert_mid['labelFilter'] or '') or alert_mid['labelOpacity'] < 0.6, alert_mid
            page.wait_for_timeout(350)
            shoot(page, 'kit-alert.png')
            page.mouse.click(10, 300)
            page.wait_for_selector('.mb-dialog', state='hidden')
            results['alert_smooth'] = {'origin': alert_origin, 'mid': alert_mid}

            # Fullscreen transition from a trigger attribute
            page.evaluate("document.querySelector('[data-mb-id=\"openFullscreen\"]').scrollIntoView({block: 'center'})")
            page.wait_for_timeout(200)
            fs_swap, fs_frames, _ = capture_swap(page, lambda: page.locator('[data-mb-id="openFullscreen"]').click())
            assert fs_frames is not None, 'no fullscreen transition ran'
            assert fs_frames[0]['transform'] == 'translateX(50%)', fs_frames[0]
            fs_inset = inset_values(fs_frames[0]['clipPath'])
            assert [(v, u) for v, u in fs_inset] == [(0.0, 'px'), (0.0, 'px'), (0.0, 'px'), (50.0, '%')], fs_frames[0]
            assert fs_frames[-1]['transform'] == 'translateX(0%)', fs_frames[-1]
            assert len(fs_swap['windows']) == 2, 'both screens are visible during the fullscreen transition'
            # The outgoing screen dims while the new one slides in.
            dim = fs_swap['windows'][0]['anims']
            assert any(anim['frames'] and any(f['filter'] for f in anim['frames']) for anim in dim), dim
            freeze_and_shoot(page, 'kit-transition-fullscreen.png')
            wait_title(page, 'Details')
            wait_settled(page)
            assert page.locator('[data-mb-id="detailStatus"]').inner_text() == 'Opened'

            # Fullscreen alert inside the details screen: a small slide from below.
            page.locator('[data-mb-id="detailAlert"]').click()
            page.wait_for_timeout(70)
            fs_alert = page.evaluate(
                """() => {
                    const dialog = document.querySelector('.mb-dialog');
                    const anim = dialog ? dialog.getAnimations()[0] : null;
                    return anim ? anim.effect.getKeyframes().map((f) => ({ t: f.transform, o: f.opacity })) : null;
                }"""
            )
            assert fs_alert and 'translateY(28px)' in (fs_alert[0]['t'] or ''), fs_alert
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-dialog', state='hidden')
            results['transition_fullscreen'] = {'first': fs_frames[0], 'last': fs_frames[-1], 'alert': fs_alert}

            # Instant transition: no animation, no cross-fade, one screen at once.
            page.evaluate("document.querySelector('[data-mb-id=\"goBack\"]').click()")
            wait_title(page, 'Kit')
            wait_settled(page)
            page.evaluate("document.querySelector('[data-mb-id=\"openInstant\"]').scrollIntoView({block: 'center'})")
            page.wait_for_timeout(200)
            inst_swap, inst_frames, _ = capture_swap(page, lambda: page.locator('[data-mb-id="openInstant"]').click())
            wait_title(page, 'Details')
            wait_settled(page)
            assert inst_frames is None, 'instant mode must not animate'
            assert all(not w['running'] for w in inst_swap['windows']), inst_swap
            assert len(inst_swap['windows']) == 1, inst_swap
            results['transition_instant'] = {'animated': False, 'windows_seen': len(inst_swap['windows'])}

            # Bottom nav → settings uses its own fullscreen transition.
            page.locator('[data-mb-id="goBack"]').click()
            wait_title(page, 'Kit')
            wait_settled(page)
            _, nav_frames, _ = capture_swap(page, lambda: page.locator('[data-mb-id="navSettings"]').click())
            assert nav_frames is not None and nav_frames[0]['transform'] == 'translateX(50%)', nav_frames
            wait_title(page, 'Settings')
            wait_settled(page)
            assert page.locator('[data-mb-id="navSettings"]').count() == 0
            page.locator('[data-mb-id="settingsClear"]').click()
            page.wait_for_timeout(300)
            assert page.evaluate("() => Object.keys(localStorage).length") == 0
            shoot(page, 'kit-settings.png')

            # --- Reduced motion: same flows, no animation ---------------------------------
            reduced = browser.new_context(viewport=VIEWPORT, reduced_motion='reduce')
            reduced_page = reduced.new_page()
            reduced_errors = []
            reduced_page.on('pageerror', lambda e: reduced_errors.append(str(e)))
            reduced_page.goto(BASE + '/web/?app=../examples/expressive/manifest.json')
            reduced_page.wait_for_selector('.app-root > .mb-window')
            reduced_page.locator('.mb-tab', has_text='Motion').click()
            reduced_page.wait_for_timeout(80)
            animation_count = reduced_page.evaluate("() => document.querySelector('.mb-tab-indicator').getAnimations().length")
            assert animation_count == 0, f'reduced motion should skip animations (got {animation_count})'
            reduced_page.locator('[data-mb-id="openFromButton"]').click()
            reduced_page.wait_for_function("() => document.querySelector('.app-root > .mb-window .mb-window-title')?.textContent === 'Details'")
            assert reduced_page.evaluate("() => document.querySelectorAll('.app-root > .mb-window').length") == 1
            assert reduced_page.evaluate("() => !!document.querySelector('.mb-window.mb-transform-running')") is False
            reduced_page.locator('.mb-window-back').click()
            reduced_page.wait_for_function("() => document.querySelector('.app-root > .mb-window .mb-window-title')?.textContent === 'Expressive'")
            reduced_page.locator('[data-mb-id="toggleExtra"]').scroll_into_view_if_needed()
            reduced_page.locator('[data-mb-id="toggleExtra"]').click()
            reduced_page.wait_for_timeout(80)
            assert reduced_page.evaluate("() => document.querySelector('[data-mb-id=\\\"extraPanel\\\"]').hidden") is True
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
