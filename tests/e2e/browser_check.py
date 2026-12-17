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

# Every `smooth` / `fullscreen` screen transition, opening and closing.
TRANSITION_EASING = 'cubic-bezier(0.65, 0.29, 0.01, 1)'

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
      startTime: a.startTime,
      delay: a.effect.getTiming().delay,
      fill: a.effect.getTiming().fill,
      easing: a.effect.getTiming().easing,
      duration: a.effect.getTiming().duration,
    })),
    contentAnims: (() => {
      const c = w.querySelector('.mb-window-content');
      if (!c) return [];
      return c.getAnimations().map((a) => ({
        frames: a.effect.getKeyframes().map((f) => ({
          opacity: f.opacity ?? null, filter: f.filter ?? null,
          transform: f.transform ?? null, clipPath: f.clipPath ?? null,
        })),
        startTime: a.startTime,
        delay: a.effect.getTiming().delay,
        fill: a.effect.getTiming().fill,
        easing: a.effect.getTiming().easing,
        duration: a.effect.getTiming().duration,
      }));
    })(),
  })),
  scrim: (() => {
    const s = document.querySelector('.mb-scrim');
    if (!s) return null;
    const cs = getComputedStyle(s);
    return { opacity: Number(cs.opacity), backdrop: cs.backdropFilter,
             anims: s.getAnimations().map((a) => ({
               frames: a.effect.getKeyframes().map((f) => ({ opacity: f.opacity ?? null, backdrop: f.backdropFilter ?? null })),
               duration: a.effect.getTiming().duration,
               easing: a.effect.getTiming().easing,
             })) };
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


def assert_label_restored(page, selector):
    """The trigger's label is fully visible again after its dialog closed."""
    state = page.evaluate(
        """(sel) => {
            const trigger = document.querySelector(sel);
            if (!trigger) return null;
            const label = trigger.querySelector('.mb-label') || trigger;
            const cs = getComputedStyle(label);
            return { opacity: Number(cs.opacity), filter: cs.filter,
                     inlineOpacity: label.style.opacity, inlineFilter: label.style.filter,
                     text: label.textContent };
        }""",
        selector,
    )
    assert state is not None, f'{selector} disappeared'
    assert abs(state['opacity'] - 1) <= 0.001, (selector, state)
    assert state['filter'] in ('none', ''), (selector, state)
    assert state['inlineOpacity'] in ('',), (selector, state)
    assert state['inlineFilter'] in ('',), (selector, state)
    return state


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


def error_toast_state(page):
    return page.evaluate("""() => {
        const el = document.querySelector('.mb-error-panel');
        if (!el) return null;
        const cs = getComputedStyle(el);
        return {
            text: el.textContent,
            length: Array.from(el.textContent).length,
            anims: el.getAnimations().length,
            animationName: cs.animationName,
            transitionDuration: cs.transitionDuration,
            borderLeft: cs.borderLeftWidth,
            bg: cs.backgroundColor,
            color: cs.color,
            role: el.getAttribute('role'),
            toast: el.classList.contains('mb-error-toast'),
        };
    }""")


def assert_error_toast(state, expected_prefix):
    assert state is not None, 'error toast missing'
    assert state['toast'] and state['role'] == 'alert', state
    assert 0 < state['length'] <= 21, state
    assert state['text'].startswith(expected_prefix), (state, expected_prefix)
    assert state['text'].endswith('…'), state
    assert state['anims'] == 0, ('error toast must not animate', state)
    assert state['animationName'] == 'none' and state['transitionDuration'] in ('0s', '0s, 0s'), state
    assert px(state['borderLeft']) == 0, state
    assert state['bg'] == 'rgb(179, 38, 30)' and state['color'] == 'rgb(255, 255, 255)', state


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
    # Drop the `round <radius>` part: its length is not one of the four insets.
    inset_part = clip_path.split(' round ')[0]
    numbers = re.findall(r'(-?\d+(?:\.\d+)?)(px|%)', inset_part)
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


def transform_translate_scale(value):
    """Parses `translate(Xpx, Ypx) scale(S)` into (x, y, s), or None."""
    match = re.search(r'translate\(([-\d.]+)px,\s*([-\d.]+)px\)\s*scale\(([-\d.]+)\)', value or '')
    if not match:
        return None
    return tuple(float(group) for group in match.groups())


def smooth_expect(rect, vw, vh):
    """Expected smooth-transition geometry for a pressed rectangle."""
    rw, rh = max(1, rect['w']), max(1, rect['h'])
    cx, cy = rect['x'] + rw / 2, rect['y'] + rh / 2
    scale = max(rw, rh) / max(vw, vh)
    dx, dy = cx - vw / 2, cy - vh / 2
    half_w, half_h = rw / (2 * scale), rh / (2 * scale)
    insets = [max(0.0, vh / 2 - half_h), max(0.0, vw / 2 - half_w),
              max(0.0, vh / 2 - half_h), max(0.0, vw / 2 - half_w)]
    return {'scale': scale, 'dx': dx, 'dy': dy, 'insets': insets}


def find_anim_containing(anims, needle):
    for anim in anims or []:
        for frame in anim.get('frames', []):
            values = [str(v) for v in frame.values() if v is not None]
            if any(needle in value for value in values):
                return anim
    return None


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
                             'Alert dialog', 'HTTP time', 'Platform & DOM', 'Showcase']:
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
            page.wait_for_timeout(380)
            assert_label_restored(page, '[data-mb-id="notify"]')

            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            page.locator('[data-mb-dialog-ok]').click()
            page.wait_for_selector('.mb-dialog', state='hidden')
            assert_no_dialog(page)
            page.wait_for_timeout(380)
            assert_label_restored(page, '[data-mb-id="notify"]')

            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-dialog', state='hidden')
            assert_no_dialog(page)
            page.wait_for_timeout(380)
            assert_label_restored(page, '[data-mb-id="notify"]')

            # Tapping the backdrop (scrim) dismisses the alert.
            page.locator('[data-mb-id="notify"]').click()
            page.wait_for_selector('.mb-dialog')
            page.mouse.click(12, 200)
            page.wait_for_selector('.mb-dialog', state='hidden')
            assert_no_dialog(page)
            page.wait_for_timeout(380)
            assert_label_restored(page, '[data-mb-id="notify"]')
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

            # Pill buttons are capped at half of the long side instead of a raw
            # 999px, so container transforms start from a natural corner radius.
            pill_radii = page.evaluate(
                """() => [...document.querySelectorAll('.mb-button, .mb-chip')].map((el) => {
                    const r = el.getBoundingClientRect();
                    return { id: el.getAttribute('data-mb-id'), w: Math.round(r.width), h: Math.round(r.height),
                             radius: parseFloat(getComputedStyle(el).borderTopLeftRadius),
                             css: getComputedStyle(el).borderTopLeftRadius };
                })"""
            )
            assert len(pill_radii) >= 2, pill_radii
            assert any(item['radius'] > 0 for item in pill_radii), pill_radii
            for item in pill_radii:
                assert item['radius'] <= max(item['w'], item['h']) / 2 + 0.5, item
                assert item['radius'] < 999 and '999' not in item['css'], item
            results['pill_radii'] = pill_radii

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
                const svg = el?.querySelector('.mb-progress-spinner');
                const arc = svg?.querySelector('.mb-spinner-arc');
                const arcAnims = arc ? arc.getAnimations() : [];
                const svgAnims = svg ? svg.getAnimations() : [];
                return {
                    indeterminate: el?.classList.contains('mb-progress-indeterminate'),
                    tag: svg ? svg.tagName.toLowerCase() : null,
                    circles: svg ? svg.querySelectorAll('circle').length : 0,
                    arcAnims: arcAnims.length,
                    arcFrames: arcAnims[0]?.effect.getKeyframes().map(f => ({
                        dash: f.strokeDasharray ?? null, offset: f.strokeDashoffset ?? null })) ?? null,
                    svgAnims: svgAnims.length,
                    border: svg ? getComputedStyle(svg).borderTopWidth : null,
                    animationName: arc ? getComputedStyle(arc).animationName : null,
                };
            }""")
            assert spinner_ok['indeterminate'] and spinner_ok['tag'] == 'svg', spinner_ok
            assert spinner_ok['circles'] == 2 and spinner_ok['arcAnims'] >= 1, spinner_ok
            assert spinner_ok['arcFrames'] and any(f['dash'] for f in spinner_ok['arcFrames']), spinner_ok
            assert spinner_ok['svgAnims'] >= 1 and px(spinner_ok['border']) == 0, spinner_ok
            assert 'mb-spinner-snake' in (spinner_ok['animationName'] or ''), spinner_ok
            results['spinner_snake'] = spinner_ok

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
                        scrollPadding: getComputedStyle(scroll).paddingTop,
                    };
                }"""
            )
            assert layout_ok['gridCols'] == 3, layout_ok
            assert layout_ok['frameChildren'] == 2, layout_ok
            assert layout_ok['scrollOverflow'] == 'auto' and layout_ok['scrollScrollable'], layout_ok
            assert 0 < layout_ok['dividerHeight'] <= 2, layout_ok
            assert px(layout_ok['cardBorder']) == 0, layout_ok
            assert layout_ok['cardRadius'] == '20px', layout_ok
            # A <scroll> inside a card is not the screen root, so its own padding stays.
            assert layout_ok['scrollPadding'] == '8px', layout_ok
            # The card shadow is softer/lighter than the old shadow-1 (alpha <= 0.045).
            card_shadow = page.evaluate("""() => {
                const cs = getComputedStyle(document.querySelector('.mb-card'));
                return { shadow: cs.boxShadow, filter: cs.filter };
            }""")
            assert card_shadow['shadow'] == 'none', card_shadow
            card_shadow['alphas'] = [float(value) for value in re.findall(r'rgba\(0, 0, 0, ([0-9.]+)\)', card_shadow['filter'])]
            assert 'drop-shadow' in card_shadow['filter'] and card_shadow['alphas'], card_shadow
            assert max(card_shadow['alphas']) <= 0.045, card_shadow
            results['card_shadow'] = card_shadow

            # Smooth corners: every painted surface is clipped to the continuous
            # corner path, measured from the element's own box. The lead-in along
            # an edge is 1.528665 x the radius (never more than half the side).
            squircle = page.evaluate("""() => {
                const state = (sel) => {
                    const el = document.querySelector(sel);
                    if (!el) return null;
                    const cs = getComputedStyle(el);
                    const r = el.getBoundingClientRect();
                    return {
                        clip: cs.clipPath, filter: cs.filter, shadow: cs.boxShadow,
                        width: r.width, height: r.height,
                        radius: parseFloat(cs.borderTopLeftRadius),
                    };
                };
                return { card: state('.mb-card'), button: state('.mb-button'), chip: state('.mb-chip'),
                         input: state('.mb-input'), badge: state('.mb-badge') };
            }""")
            EXTENSION = 1.528665
            for name in ('card', 'button', 'chip', 'badge'):
                item = squircle[name]
                assert item and item['clip'].startswith('path("M '), (name, item)
                assert ' C ' in item['clip'] and item['clip'].endswith(' Z")'), (name, item)
                points = [float(value) for value in re.findall(r'-?\d+(?:\.\d+)?', item['clip'])]
                assert points[0] == 0, (name, points[:4])
                clamped = min(item['radius'], item['width'] / 2, item['height'] / 2)
                lead = min(item['height'] / 2, EXTENSION * clamped)
                assert abs(points[1] - lead) <= 0.01, (name, item['radius'], points[1], lead)
                xs, ys = points[::2], points[1::2]
                assert -0.5 <= min(xs) and max(xs) <= item['width'] + 0.5, (name, max(xs), item['width'])
                assert -0.5 <= min(ys) and max(ys) <= item['height'] + 0.5, (name, max(ys), item['height'])
                item['points'] = points
            # Pill controls keep their pill radius; the field keeps its 4px top corners.
            assert squircle['button']['radius'] >= 24, squircle['button']
            assert squircle['input']['radius'] == 4, squircle['input']
            # An outer box-shadow would be erased by the clip, so the shadowed
            # surfaces carry the same shadow as a drop-shadow instead.
            assert squircle['card']['shadow'] == 'none' and 'drop-shadow' in squircle['card']['filter'], squircle['card']
            assert squircle['button']['shadow'] == 'none' and 'drop-shadow' in squircle['button']['filter'], squircle['button']
            # An inset ring is inside the box, where the clip does not reach.
            assert 'inset' in squircle['chip']['shadow'] and squircle['chip']['filter'] == 'none', squircle['chip']
            results['squircle'] = {
                name: {'radius': item['radius'], 'lead': item.get('points', [None, None])[1], 'clip': item['clip'][:44] + '…'}
                for name, item in squircle.items() if item
            }

            # No ripple anywhere: the effect was removed from the design system.
            assert page.evaluate("document.querySelectorAll('.mb-ripple').length") == 0
            page.evaluate("document.querySelector('.mb-window-content').scrollTop = 0")
            page.evaluate("""() => document.querySelector('[data-mb-id="agree"]').scrollIntoView({block: 'center', behavior: 'instant'})""")
            page.evaluate("""() => document.querySelector('[data-mb-id="agree"]').scrollIntoView({block: 'center', behavior: 'instant'})""")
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
            # The dialog carries the smooth-corner clip (inline, because the entrance
            # animation drives clip-path while it morphs out of the trigger) and a
            # drop-shadow, since a clip would erase an outer box-shadow.
            dialog_surface = page.evaluate("""() => {
                const el = document.querySelector('.mb-dialog');
                const cs = getComputedStyle(el);
                return { clip: el.style.clipPath, computed: cs.clipPath, filter: cs.filter,
                         shadow: cs.boxShadow, radius: parseFloat(cs.borderTopLeftRadius) };
            }""")
            assert dialog_surface['clip'].startswith('path("M '), dialog_surface
            assert dialog_surface['radius'] == 24, dialog_surface
            assert 'drop-shadow' in dialog_surface['filter'] and dialog_surface['shadow'] == 'none', dialog_surface
            assert native_dialogs == [], f'browser alert() was used: {native_dialogs}'
            page.wait_for_timeout(250)
            shoot(page, 'dialog.png')
            page.locator('[data-mb-dialog-ok]').click()
            page.wait_for_selector('.mb-dialog', state='hidden')
            page.wait_for_timeout(380)
            dialog_ok_label = assert_label_restored(page, '[data-mb-id="showAlert"]')

            page.locator('[data-mb-id="showQueued"]').click()
            page.wait_for_selector('.mb-dialog')
            assert page.locator('.mb-dialog-message').inner_text() == 'First alert'
            page.keyboard.press('Enter')
            page.wait_for_function("document.querySelector('.mb-dialog-message')?.textContent === 'Second alert'")
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-dialog', state='hidden')
            page.wait_for_timeout(380)
            # Two alerts in a row must not leave the trigger's label blurred.
            queued_label = assert_label_restored(page, '[data-mb-id="showQueued"]')
            assert page.locator('[data-mb-id="status"]').inner_text() == 'Two alerts queued'
            results['dialog'] = {'native_dialogs': native_dialogs, 'queued': ['First alert', 'Second alert'],
                                 'trigger_label': {'ok': dialog_ok_label, 'queued': queued_label}}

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
            assert page.evaluate("() => document.querySelector('[data-mb-id=\"loading\"]').hidden") is True
            # Slow the fetch down so the horizontal loading loop can be observed.
            page.evaluate("""() => {
                const original = window.fetch.bind(window);
                window.fetch = async (...args) => {
                    if (String(args[0]).includes('api/time')) {
                        await new Promise((resolve) => setTimeout(resolve, 450));
                    }
                    return original(...args);
                };
            }""")
            page.locator('[data-mb-id="fetchLocal"]').click()
            page.wait_for_selector('[data-mb-id="loading"]:not([hidden])', timeout=2000)
            page.wait_for_timeout(60)
            loading_state = page.evaluate("""() => {
                const el = document.querySelector('[data-mb-id="loading"]');
                const bar = el.querySelector('.mb-progress-linear-bar');
                const track = el.querySelector('.mb-progress-linear-track');
                const box = el.getBoundingClientRect();
                const card = document.querySelector('.mb-card').getBoundingClientRect();
                const anims = bar ? bar.getAnimations() : [];
                return {
                    visible: !el.hidden && box.height > 0,
                    linear: el.classList.contains('mb-progress-linear') && el.classList.contains('mb-progress-linear-indeterminate'),
                    status: document.querySelector('[data-mb-id="status"]').textContent,
                    barWidth: bar ? Math.round(bar.getBoundingClientRect().width) : 0,
                    trackWidth: track ? Math.round(track.getBoundingClientRect().width) : 0,
                    anims: anims.length,
                    frames: anims[0]?.effect.getKeyframes().map(f => ({ left: f.left ?? null, width: f.width ?? null })) ?? null,
                    animationName: bar ? getComputedStyle(bar).animationName : null,
                    aboveCard: box.top <= card.top + 1,
                };
            }""")
            assert loading_state['visible'] and loading_state['linear'], loading_state
            assert loading_state['status'] == 'Loading local test API...', loading_state
            assert loading_state['barWidth'] > 30 and loading_state['trackWidth'] > loading_state['barWidth'], loading_state
            assert loading_state['anims'] >= 1 and 'mb-linear-loop' in (loading_state['animationName'] or ''), loading_state
            assert loading_state['frames'] and any(f['left'] for f in loading_state['frames']), loading_state
            assert loading_state['aboveCard'], loading_state
            freeze_and_shoot(page, 'http-time-loading.png', at=120)
            page.wait_for_function(
                "() => document.querySelector('[data-mb-id=\"status\"]').textContent.startsWith('OK from Local test API')",
                timeout=5000,
            )
            wait_hidden(page, '[data-mb-id="loading"]', True, timeout=3000)
            assert page.evaluate("() => document.querySelector('[data-mb-id=\"loading\"]').getBoundingClientRect().height") == 0
            results['http_loading'] = loading_state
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

            # --- Error demos: instant error toast with a ~20-char summary ------------------
            page.goto(BASE + '/web/?app=../examples/errors/parse-error/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            parse_toast = error_toast_state(page)
            assert_error_toast(parse_toast, 'Mismatched closing')
            assert any('UI_PARSE_ERROR' in e and 'app/main.ui:3:40' in e for e in console_errors), console_errors
            results['parse_error'] = parse_toast
            shoot(page, 'error-parse.png')

            page.goto(BASE + '/web/?app=../examples/errors/undefined-handler/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            handler_toast = error_toast_state(page)
            assert_error_toast(handler_toast, 'Event handler not de')
            assert any('UI_EVENT_HANDLER_NOT_FOUND' in e and 'missingAction' in e for e in console_errors), console_errors
            results['undefined_handler'] = handler_toast
            shoot(page, 'error-handler.png')

            page.goto(BASE + '/web/?app=../examples/errors/runtime-error/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            page.locator('[data-mb-id="explode"]').click()
            page.wait_for_selector('.mb-error-panel')
            runtime_toast = error_toast_state(page)
            assert_error_toast(runtime_toast, 'UI.set: no element o')
            assert any('UI_ELEMENT_NOT_FOUND' in e and 'doesNotExist' in e for e in console_errors), console_errors
            results['runtime_error'] = runtime_toast
            shoot(page, 'error-runtime.png')

            page.goto(BASE + '/web/?app=../examples/does-not-exist/manifest.json')
            page.wait_for_selector('.mb-error-panel')
            missing_toast = error_toast_state(page)
            assert_error_toast(missing_toast, 'Manifest file not fo')
            assert any('MANIFEST_NOT_FOUND' in e and 'manifest.json' in e for e in console_errors), console_errors
            results['missing_manifest'] = missing_toast

            # --- Expressive: smooth transition, tabs, list, sheet-free widgets ------------
            page.goto(BASE + '/web/?app=../examples/expressive/manifest.json')
            page.wait_for_selector('.app-root > .mb-window')
            wait_title(page, 'Expressive')
            assert_fullscreen(page, 'expressive')
            expressive_brand = brand(page)
            assert expressive_brand['primary'] == '#449966', expressive_brand
            # Root <scroll padding="20"> no longer doubles the window content's 20px.
            scroll_pad = page.evaluate("""() => {
                const content = document.querySelector('.mb-window-content');
                const scroll = content.querySelector(':scope > .mb-scroll');
                const card = scroll.querySelector('.mb-card');
                return { content: getComputedStyle(content).paddingLeft,
                         scroll: getComputedStyle(scroll).paddingLeft,
                         cardX: Math.round(card.getBoundingClientRect().x),
                         scrollX: Math.round(scroll.getBoundingClientRect().x) };
            }""")
            assert scroll_pad['content'] == '20px' and scroll_pad['scroll'] == '0px', scroll_pad
            assert scroll_pad['cardX'] == scroll_pad['scrollX'], scroll_pad
            assert scroll_pad['scrollX'] == 40, ('centred 880px editorial measure inside 960px', scroll_pad)
            results['scroll_padding'] = scroll_pad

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

            # --- Smooth transition: move + long-side scale + crop, no blur -----------------
            origin_button = rect_of(page, '[data-mb-id="openDetailsFromCard"]')
            swap, frames, mid_state = capture_swap(page, lambda: page.locator('[data-mb-id="openDetailsFromCard"]').click())
            assert frames is not None, 'no smooth transition ran'
            vw, vh = VIEWPORT['width'], VIEWPORT['height']
            geo = smooth_expect(origin_button, vw, vh)
            # First frame: moved to the pressed element's centre and scaled to its long side.
            first_transform = transform_translate_scale(frames[0]['transform'])
            assert first_transform is not None, frames[0]
            assert abs(first_transform[0] - geo['dx']) <= 1.5, (first_transform, geo, origin_button)
            assert abs(first_transform[1] - geo['dy']) <= 1.5, (first_transform, geo, origin_button)
            assert abs(first_transform[2] - geo['scale']) <= 0.002, (first_transform, geo, origin_button)
            first_inset = inset_values(frames[0]['clipPath'])
            assert len(first_inset) == 4 and all(u == 'px' for _v, u in first_inset), frames[0]
            for (value, _unit), want in zip(first_inset, geo['insets']):
                assert abs(value - want) <= 2, (first_inset, geo['insets'], geo)
            last_transform = transform_translate_scale(frames[-1]['transform'])
            assert last_transform is not None and abs(last_transform[0]) <= 0.01 and abs(last_transform[1]) <= 0.01 and abs(last_transform[2] - 1) <= 0.001, frames[-1]
            last_inset = inset_values(frames[-1]['clipPath'])
            assert [v for v, _u in last_inset] == [0, 0, 0, 0], frames[-1]
            assert swap is not None and len(swap['windows']) == 2, 'both screens stay visible during the transition'
            assert [w['title'] for w in swap['windows']] == ['Expressive', 'Details'], [w['title'] for w in swap['windows']]
            # The outgoing screen shrinks to 0.94 behind the expanding screen.
            behind_scale = find_anim_containing(swap['windows'][0]['anims'], 'scale(0.94)')
            assert behind_scale is not None, swap['windows'][0]['anims']
            assert behind_scale['easing'] == TRANSITION_EASING, behind_scale
            behind_transforms = [f['transform'] for f in behind_scale['frames'] if f['transform']]
            assert any('scale(1)' in v for v in behind_transforms) and any('scale(0.94)' in v for v in behind_transforms), behind_transforms
            # Scrim darkens only: never a backdrop blur.
            scrim_state = (mid_state or swap)['scrim']
            assert scrim_state is not None and scrim_state['backdrop'] == 'none', scrim_state
            assert scrim_state['opacity'] > 0, scrim_state
            assert scrim_state['anims'] and scrim_state['anims'][0]['easing'] == TRANSITION_EASING, scrim_state
            assert all(not f['backdrop'] for anim in scrim_state['anims'] for f in anim['frames']), scrim_state
            # Content blur + fade start on the exact same frame as the transform.
            incoming = swap['windows'][-1]
            incoming_primary = next(a for a in incoming['anims'] if a['fill'] == 'both' and a['frames'] and a['frames'][0]['clipPath'])
            # Both directions use cubic-bezier(0.65, 0.29, 0.01, 1).
            assert incoming_primary['easing'] == TRANSITION_EASING, incoming_primary
            content_anim = find_anim_containing(incoming['contentAnims'], 'blur')
            assert content_anim is not None, incoming['contentAnims']
            assert content_anim['easing'] == TRANSITION_EASING, content_anim
            assert content_anim['delay'] == 0 and content_anim['fill'] == 'both', content_anim
            assert float(content_anim['frames'][0]['opacity'] or 0) == 0, content_anim
            assert 'blur' in (content_anim['frames'][0]['filter'] or ''), content_anim
            assert content_anim['duration'] == incoming_primary['duration'], (content_anim['duration'], incoming_primary['duration'])
            # Start times are known one frame later (the first sample is taken before paint).
            mid_in = (mid_state or swap)['windows'][-1]
            mid_primary = next(a for a in mid_in['anims'] if a['fill'] == 'both' and a['frames'] and a['frames'][0]['clipPath'])
            mid_content = find_anim_containing(mid_in['contentAnims'], 'blur')
            assert mid_content is not None and mid_content['startTime'] is not None and mid_primary['startTime'] is not None, (mid_content, mid_primary)
            assert abs(mid_content['startTime'] - mid_primary['startTime']) <= 1, (mid_content['startTime'], mid_primary['startTime'])
            assert mid_content['delay'] == 0 and mid_content['fill'] == 'both', mid_content
            # Capture the transition at a fixed moment (both screens on stage).
            freeze_and_shoot(page, 'expressive-transition.png')
            wait_title(page, 'Details')
            assert_fullscreen(page, 'expressive-details')
            assert brand(page)['primary'] == '#3A6DF0'
            shoot(page, 'expressive-details.png')
            results['transition_smooth'] = {
                'origin': origin_button, 'geometry': geo, 'first_transform': first_transform,
                'first_inset': first_inset, 'last_inset': last_inset, 'behind_scale': behind_scale,
                'content': content_anim, 'scrim': scrim_state,
            }

            # Reverse: the outgoing screen shrinks back into the origin rectangle while
            # the background screen (0.94, dimmed) recovers on the same timeline/easing.
            back_swap, back_frames, back_mid = capture_swap(page, lambda: page.locator('.mb-window-back').click())
            assert back_frames is not None, 'no reverse transition ran'
            mid_back = back_mid or back_swap
            assert [w['title'] for w in back_swap['windows']] == ['Expressive', 'Details'], [w['title'] for w in back_swap['windows']]
            back_last_transform = transform_translate_scale(back_frames[-1]['transform'])
            assert back_last_transform is not None, back_frames[-1]
            assert abs(back_last_transform[0] - geo['dx']) <= 1.5 and abs(back_last_transform[1] - geo['dy']) <= 1.5, (back_last_transform, geo)
            assert abs(back_last_transform[2] - geo['scale']) <= 0.002, (back_last_transform, geo)
            back_inset = inset_values(back_frames[-1]['clipPath'])
            for (value, _u), want in zip(back_inset, geo['insets']):
                assert abs(value - want) <= 2, (back_inset, geo['insets'])
            child_window = back_swap['windows'][1]
            child_primary = next(a for a in child_window['anims'] if a['fill'] == 'both' and a['frames'] and a['frames'][0]['clipPath'])
            assert child_primary['easing'] == TRANSITION_EASING, child_primary
            behind_restore = find_anim_containing(back_swap['windows'][0]['anims'], 'scale(0.94)')
            assert behind_restore is not None, back_swap['windows'][0]['anims']
            behind_restore_transforms = [f['transform'] for f in behind_restore['frames'] if f['transform']]
            assert any('scale(0.94)' in v for v in behind_restore_transforms) and any('scale(1)' in v for v in behind_restore_transforms), behind_restore_transforms
            assert behind_restore['duration'] == child_primary['duration'], (behind_restore['duration'], child_primary['duration'])
            assert behind_restore['easing'] == child_primary['easing'], (behind_restore['easing'], child_primary['easing'])
            mid_child = mid_back['windows'][1]
            mid_parent = mid_back['windows'][0]
            mid_child_primary = next(a for a in mid_child['anims'] if a['fill'] == 'both' and a['frames'] and a['frames'][0]['clipPath'])
            mid_behind = find_anim_containing(mid_parent['anims'], 'scale(0.94)')
            assert mid_behind is not None and mid_behind['startTime'] is not None and mid_child_primary['startTime'] is not None, (mid_behind, mid_child_primary)
            assert abs(mid_behind['startTime'] - mid_child_primary['startTime']) <= 1, (mid_behind['startTime'], mid_child_primary['startTime'])
            assert mid_behind['duration'] == mid_child_primary['duration'], (mid_behind['duration'], mid_child_primary['duration'])
            back_scrim = back_swap['scrim']
            assert back_scrim is not None and back_scrim['opacity'] > 0 and back_scrim['backdrop'] == 'none', back_scrim
            assert back_scrim['anims'], 'the scrim fades out with the reverse transition'
            assert back_scrim['anims'][0]['duration'] == child_primary['duration'], (back_scrim['anims'][0], child_primary['duration'])
            assert back_scrim['anims'][0]['easing'] == child_primary['easing'], back_scrim['anims'][0]
            mid_scrim = mid_back.get('scrim')
            assert mid_scrim and mid_scrim['anims'] and mid_scrim['anims'][0].get('duration') == mid_child_primary['duration'], mid_scrim
            child_content = find_anim_containing(child_window['contentAnims'], 'blur')
            assert child_content is not None, child_window['contentAnims']
            assert child_content['delay'] == 0, child_content
            mid_child_content = find_anim_containing(mid_child['contentAnims'], 'blur')
            assert mid_child_content and mid_child_content['startTime'] is not None, mid_child['contentAnims']
            assert abs(mid_child_content['startTime'] - mid_child_primary['startTime']) <= 1, (mid_child_content['startTime'], mid_child_primary['startTime'])
            wait_title(page, 'Expressive')
            wait_settled(page)
            assert brand(page)['primary'] == '#449966'
            results['transition_smooth_back'] = {
                'last_inset': back_inset, 'windows': len(back_swap['windows']),
                'behind_restore': behind_restore, 'child_primary': child_primary,
                'scrim': back_scrim, 'content': child_content,
            }

            # From a list row: the transform starts at the row, not the whole list, and the
            # scroll position of the screen is restored when UI.back() returns to it.
            page.locator('.mb-tab', has_text='Motion').click()
            page.wait_for_timeout(450)
            page.locator('[data-mb-id="motionListItem"]').scroll_into_view_if_needed()
            page.wait_for_timeout(250)
            origin_item = rect_of(page, '[data-mb-id="motionListItem"]')
            _, item_frames, _ = capture_swap(page, lambda: page.locator('[data-mb-id="motionListItem"]').click())
            assert item_frames is not None
            item_geo = smooth_expect(origin_item, vw, vh)
            item_transform = transform_translate_scale(item_frames[0]['transform'])
            assert item_transform is not None, item_frames[0]
            assert abs(item_transform[0] - item_geo['dx']) <= 1.5 and abs(item_transform[1] - item_geo['dy']) <= 1.5, (item_transform, item_geo, origin_item)
            assert abs(item_transform[2] - item_geo['scale']) <= 0.002, (item_transform, item_geo)
            item_first = inset_values(item_frames[0]['clipPath'])
            for (value, _unit), want in zip(item_first, item_geo['insets']):
                assert abs(value - want) <= 2, (item_first, item_geo['insets'])
            assert origin_item['h'] < 100, 'the list row, not the whole list, is the origin'
            wait_title(page, 'Details')
            wait_settled(page)
            page.locator('[data-mb-id="goBack"]').click()
            wait_title(page, 'Expressive')
            wait_settled(page)
            page.evaluate("document.querySelector('.mb-window-content').scrollTop = 0")
            page.wait_for_timeout(150)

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
                    const cs = getComputedStyle(menu);
                    const item = menu.querySelector('.mb-menu-item');
                    const selected = menu.querySelector('.mb-menu-item-selected');
                    const check = selected?.querySelector('.mb-menu-check');
                    const selStyle = selected ? getComputedStyle(selected) : null;
                    const plan = (value) => Math.round(parseFloat(value));
                    return { items: menu.querySelectorAll('.mb-menu-item').length,
                             animated: menu.getAnimations().length >= 1,
                             expanded: trigger.getAttribute('aria-expanded'),
                             selected: selected?.querySelector('.mb-menu-label')?.textContent,
                             radius: cs.borderTopLeftRadius, shadow: cs.boxShadow,
                             clip: cs.clipPath, filter: cs.filter,
                             padding: [cs.paddingTop, cs.paddingRight, cs.paddingBottom, cs.paddingLeft].map(plan),
                             menuW: Math.round(menu.getBoundingClientRect().width),
                             itemW: Math.round(item.getBoundingClientRect().width),
                             itemH: item.offsetHeight,
                             itemRadius: getComputedStyle(item).borderTopLeftRadius,
                             selectedBg: selStyle?.backgroundColor, selectedColor: selStyle?.color,
                             selectedWeight: selStyle?.fontWeight,
                             check: !!check, checkOpacity: check ? Number(getComputedStyle(check).opacity) : null,
                             checks: menu.querySelectorAll('.mb-menu-check').length };
                }"""
            )
            assert menu_state['items'] == 4 and menu_state['expanded'] == 'true', menu_state
            assert menu_state['selected'] == 'Most recent', menu_state
            assert px(menu_state['radius']) >= 16, menu_state
            # The shell is clipped to the smooth-corner path and keeps its soft
            # shadow through a drop-shadow, which follows that outline.
            assert menu_state['clip'].startswith('path("M '), menu_state
            assert 'drop-shadow' in menu_state['filter'] and menu_state['shadow'] == 'none', menu_state
            # The shell has no inset: the rows own their horizontal padding and
            # reach both menu edges (full-width hover / focus rectangle).
            assert menu_state['padding'] == [0, 0, 0, 0], menu_state
            assert abs(menu_state['menuW'] - menu_state['itemW']) <= 1, menu_state
            assert menu_state['itemH'] >= 46, menu_state
            assert px(menu_state['itemRadius']) == 0, menu_state
            # Selection is marked by the trailing check only, never by a row fill.
            assert menu_state['selectedBg'] in ('rgba(0, 0, 0, 0)', 'transparent'), menu_state
            assert menu_state['check'] and menu_state['checks'] == 4, menu_state
            page.wait_for_timeout(260)
            check_opacity = page.evaluate("() => Number(getComputedStyle(document.querySelector('.mb-menu-item-selected .mb-menu-check')).opacity)")
            assert check_opacity > 0.9, check_opacity
            menu_state['checkOpacity'] = check_opacity
            assert px(page.evaluate("() => getComputedStyle(document.querySelector('.mb-menu-item:not(.mb-menu-item-selected) .mb-menu-check')).opacity")) == 0
            # Hovering paints the whole row width and nothing outside it.
            page.locator('.mb-menu-item', has_text='Alphabetical').hover()
            page.wait_for_timeout(180)
            hover_state = page.evaluate(
                """() => {
                    const menu = document.querySelector('.mb-menu');
                    const item = document.querySelector('.mb-menu-item-active');
                    if (!item) return null;
                    const r = item.getBoundingClientRect();
                    const m = menu.getBoundingClientRect();
                    return { bg: getComputedStyle(item).backgroundColor,
                             x: Math.round(r.x), right: Math.round(r.right),
                             menuX: Math.round(m.x), menuRight: Math.round(m.right) };
                }"""
            )
            assert hover_state is not None, 'hovering a row must give it the active highlight'
            assert hover_state['bg'] != 'rgba(0, 0, 0, 0)', hover_state
            assert abs(hover_state['x'] - hover_state['menuX']) <= 1 and abs(hover_state['right'] - hover_state['menuRight']) <= 1, hover_state
            menu_state['hover'] = hover_state
            shoot(page, 'expressive-select.png')
            # Reopen for the keyboard selection: the hover moved the active row.
            page.keyboard.press('Escape')
            page.wait_for_selector('.mb-menu', state='detached')
            page.locator('[data-mb-id="sort"]').click()
            page.wait_for_selector('.mb-menu[role="listbox"]')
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
            # Bubble colours: sent = Primary/on-primary, received = Primary Container; no shadow.
            bubble_styles = page.evaluate("""() => [...document.querySelectorAll('.mb-chat-row')].map((row) => {
                const bubble = row.querySelector('.mb-chat-bubble');
                const cs = getComputedStyle(bubble);
                return { sent: row.classList.contains('mb-chat-row-sent'),
                         bg: cs.backgroundColor, color: cs.color, shadow: cs.boxShadow,
                         clip: bubble.style.clipPath };
            })""")
            for style in bubble_styles:
                assert style['shadow'] == 'none', style
                assert style['clip'].startswith('path("M '), style
                if style['sent']:
                    assert style['bg'] == 'rgb(68, 153, 102)', style
                    assert style['color'] == 'rgb(255, 255, 255)', style
                else:
                    assert style['bg'] == 'rgb(218, 235, 224)', style
                    assert style['color'] == 'rgb(26, 58, 39)', style
            # The 4px corner that points at the sender is on opposite sides.
            sent_clip = next(item['clip'] for item in bubble_styles if item['sent'])
            received_clip = next(item['clip'] for item in bubble_styles if not item['sent'])
            assert sent_clip != received_clip, bubble_styles
            results['chat_bubbles'] = bubble_styles
            # Tonal is the dominant secondary style; outlined is gone from the examples.
            button_styles = page.evaluate("""() => {
                const large = document.querySelector('[data-mb-id="btnLarge"]');
                const run = document.querySelector('[data-mb-id="btnRun"]');
                return { tonal: document.querySelectorAll('.mb-button-tonal').length,
                         outlined: document.querySelectorAll('.mb-button-outlined').length,
                         filled: document.querySelectorAll('.mb-button-filled').length,
                         largeBg: getComputedStyle(large).backgroundColor,
                         runBg: getComputedStyle(run).backgroundColor };
            }""")
            assert button_styles['outlined'] == 0 and button_styles['tonal'] >= 6, button_styles
            assert button_styles['tonal'] > button_styles['filled'], button_styles
            assert button_styles['largeBg'] == 'rgb(218, 235, 224)', button_styles
            assert button_styles['runBg'] == 'rgb(68, 153, 102)', button_styles
            results['buttons_tonal'] = button_styles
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
            page.evaluate("document.querySelector('[data-mb-id=\"queue\"]').scrollIntoView({block: 'center', behavior: 'instant'})")
            page.wait_for_timeout(180)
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
            # The proxy caret fades in over 110ms from its next animation frame;
            # wait for the fade to land instead of guessing a sleep length.
            page.wait_for_function(
                "getComputedStyle(document.querySelector('.mb-caret')).opacity === '1'", timeout=3000)
            caret_pos = page.evaluate(
                "(() => { const c = document.querySelector('.mb-caret'); return { opacity: getComputedStyle(c).opacity, transform: c.style.transform }; })()")
            assert caret_pos['opacity'] == '1', caret_pos
            assert 'translate3d' in caret_pos['transform'], caret_pos
            # While typing the caret stays solid (the blink animation is paused);
            # it blinks again a moment after the last keystroke.
            typing_caret = page.evaluate(
                """() => {
                    const caret = document.querySelector('.mb-caret');
                    const cs = getComputedStyle(caret);
                    return { typing: caret.classList.contains('mb-caret-typing'),
                             animation: cs.animationName, background: cs.backgroundColor };
                }"""
            )
            assert typing_caret['typing'] and typing_caret['animation'] == 'none', typing_caret
            assert typing_caret['background'] not in ('rgba(0, 0, 0, 0)', 'transparent'), typing_caret
            page.wait_for_timeout(1000)
            idle_caret = page.evaluate(
                """() => {
                    const caret = document.querySelector('.mb-caret');
                    return { typing: caret.classList.contains('mb-caret-typing'),
                             animation: getComputedStyle(caret).animationName };
                }"""
            )
            assert not idle_caret['typing'] and idle_caret['animation'] == 'mb-caret-blink', idle_caret
            results['caret_blink'] = {'typing': typing_caret, 'idle': idle_caret}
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

            # Alert: smooth dialog moves from the pressed button, scales and unclips,
            # its content blurs/fades on the same frame; the screen behind never scales.
            page.evaluate("document.querySelector('[data-mb-id=\"alertHere\"]').scrollIntoView({block: 'center', behavior: 'instant'})")
            page.wait_for_timeout(200)
            alert_origin = rect_of(page, '[data-mb-id="alertHere"]')
            page.locator('[data-mb-id="alertHere"]').click()
            page.wait_for_timeout(80)
            alert_mid = page.evaluate(
                """() => {
                    const dialog = document.querySelector('.mb-dialog');
                    const label = document.querySelector('[data-mb-id="alertHere"] .mb-label');
                    const backdrop = document.querySelector('.mb-dialog-backdrop');
                    const win = document.querySelector('.app-root > .mb-window');
                    const anim = dialog ? dialog.getAnimations()[0] : null;
                    const parts = ['.mb-dialog-title', '.mb-dialog-message', '.mb-dialog-actions'].map((sel) => {
                        const part = dialog?.querySelector(sel);
                        const a = part ? part.getAnimations()[0] : null;
                        return a ? {
                            delay: a.effect.getTiming().delay, fill: a.effect.getTiming().fill,
                            duration: a.effect.getTiming().duration, startTime: a.startTime,
                            frames: a.effect.getKeyframes().map((f) => ({ opacity: f.opacity ?? null, filter: f.filter ?? null })),
                        } : null;
                    });
                    return {
                        frames: anim ? anim.effect.getKeyframes().map((f) => ({
                            transform: f.transform ?? null, clipPath: f.clipPath ?? null, opacity: f.opacity ?? null })) : null,
                        dialogStart: anim ? anim.startTime : null,
                        dialogDuration: anim ? anim.effect.getTiming().duration : null,
                        dialogW: dialog ? dialog.offsetWidth : null,
                        dialogH: dialog ? dialog.offsetHeight : null,
                        backdropFilter: backdrop ? getComputedStyle(backdrop).backdropFilter : null,
                        backdropAnims: backdrop ? backdrop.getAnimations().length : 0,
                        windowAnims: win ? win.getAnimations().map((a) => a.effect.getKeyframes().map((f) => f.transform ?? null)) : [],
                        content: parts,
                        labelFilter: label ? getComputedStyle(label).filter : null,
                        labelOpacity: label ? Number(getComputedStyle(label).opacity) : null,
                    };
                }"""
            )
            assert alert_mid['frames'] is not None, 'the alert did not animate'
            assert alert_mid['backdropFilter'] == 'none', alert_mid
            assert alert_mid['windowAnims'] == [], ('the screen behind an alert must not shrink', alert_mid['windowAnims'])
            alert_scale = max(alert_origin['w'], alert_origin['h']) / max(alert_mid['dialogW'], alert_mid['dialogH'])
            alert_dx = alert_origin['x'] + alert_origin['w'] / 2 - vw / 2
            alert_dy = alert_origin['y'] + alert_origin['h'] / 2 - vh / 2
            alert_transform = transform_translate_scale(alert_mid['frames'][0]['transform'])
            assert alert_transform is not None, alert_mid['frames'][0]
            assert abs(alert_transform[0] - alert_dx) <= 1.5 and abs(alert_transform[1] - alert_dy) <= 1.5, (alert_transform, alert_dx, alert_dy)
            assert abs(alert_transform[2] - alert_scale) <= 0.01, (alert_transform, alert_scale)
            first_alert_inset = inset_values(alert_mid['frames'][0]['clipPath'])
            half_w, half_h = alert_origin['w'] / (2 * alert_scale), alert_origin['h'] / (2 * alert_scale)
            want_alert_insets = [max(0.0, alert_mid['dialogH'] / 2 - half_h), max(0.0, alert_mid['dialogW'] / 2 - half_w),
                                 max(0.0, alert_mid['dialogH'] / 2 - half_h), max(0.0, alert_mid['dialogW'] / 2 - half_w)]
            for (value, _u), want in zip(first_alert_inset, want_alert_insets):
                assert abs(value - want) <= 2, (first_alert_inset, want_alert_insets)
            assert alert_transform[2] < 0.8, 'the dialog visibly starts smaller (long-side scale)'
            for part in alert_mid['content']:
                assert part is not None, alert_mid['content']
                assert part['delay'] == 0 and part['fill'] == 'both', part
                assert abs(part['startTime'] - alert_mid['dialogStart']) <= 1, (part['startTime'], alert_mid['dialogStart'])
                assert float(part['frames'][0]['opacity'] or 0) == 0 and 'blur' in (part['frames'][0]['filter'] or ''), part
            assert 'blur' in (alert_mid['labelFilter'] or '') or alert_mid['labelOpacity'] < 0.6, alert_mid
            page.wait_for_timeout(380)
            shoot(page, 'kit-alert.png')
            page.mouse.click(10, 300)
            page.wait_for_selector('.mb-dialog', state='hidden')
            page.wait_for_timeout(380)
            assert_label_restored(page, '[data-mb-id="alertHere"]')
            results['alert_smooth'] = {
                'origin': alert_origin, 'mid': alert_mid, 'scale': alert_scale,
                'transform': alert_transform, 'insets': first_alert_inset,
            }

            # Header back restores the main screen's scroll position too.
            page.evaluate("document.querySelector('[data-mb-id=\"openSmooth\"]').scrollIntoView({block: 'center', behavior: 'instant'})")
            page.wait_for_timeout(220)
            header_scroll_before = page.evaluate("() => document.querySelector('.mb-window-content').scrollTop")
            page.locator('[data-mb-id="openSmooth"]').click()
            wait_title(page, 'Details')
            wait_settled(page)
            page.locator('.mb-window-back').click()
            wait_title(page, 'Kit')
            wait_settled(page)
            header_scroll_after = page.evaluate("() => document.querySelector('.mb-window-content').scrollTop")
            assert header_scroll_before > 100 and abs(header_scroll_after - header_scroll_before) <= 2, (header_scroll_before, header_scroll_after)
            results['header_back_scroll'] = {'before': header_scroll_before, 'after': header_scroll_after}

            # Fullscreen transition from a trigger attribute: old screen slides 50vw left + dims.
            page.evaluate("document.querySelector('[data-mb-id=\"openFullscreen\"]').scrollIntoView({block: 'center', behavior: 'instant'})")
            page.wait_for_timeout(220)
            fs_scroll_before = page.evaluate("() => document.querySelector('.mb-window-content').scrollTop")
            assert fs_scroll_before > 100, fs_scroll_before
            fs_swap, fs_frames, _ = capture_swap(page, lambda: page.locator('[data-mb-id="openFullscreen"]').click())
            assert fs_frames is not None, 'no fullscreen transition ran'
            assert fs_frames[0]['transform'] == 'translateX(50%)', fs_frames[0]
            fs_inset = inset_values(fs_frames[0]['clipPath'])
            assert [(v, u) for v, u in fs_inset] == [(0.0, 'px'), (0.0, 'px'), (0.0, 'px'), (50.0, '%')], fs_frames[0]
            assert fs_frames[-1]['transform'] == 'translateX(0%)', fs_frames[-1]
            assert len(fs_swap['windows']) == 2, 'both screens are visible during the fullscreen transition'
            # The outgoing screen slides about 50vw to the left and dims while the new one enters.
            dim = fs_swap['windows'][0]['anims']
            old_slide = find_anim_containing(dim, 'translateX(-50%)')
            assert old_slide is not None, dim
            fs_primary = next(a for a in fs_swap['windows'][-1]['anims'] if a['fill'] == 'both' and a['frames'] and a['frames'][0]['clipPath'])
            assert fs_primary['easing'] == TRANSITION_EASING, fs_primary
            assert old_slide['easing'] == TRANSITION_EASING, old_slide
            assert any(f['filter'] for f in old_slide['frames'] if f['filter']), old_slide
            assert any(f['transform'] and 'translateX(0%)' in f['transform'] for f in old_slide['frames']), old_slide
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
            page.wait_for_timeout(380)
            assert_label_restored(page, '[data-mb-id="detailAlert"]')
            results['transition_fullscreen'] = {
                'first': fs_frames[0], 'last': fs_frames[-1], 'alert': fs_alert,
                'old_slide': old_slide,
            }

            # Going back from a fullscreen forward replays fullscreen in reverse
            # (the parent screen slides back from -50vw) even though it is smooth by default.
            fb_swap, fb_frames, fb_mid = capture_swap(page, lambda: page.locator('[data-mb-id="goBack"]').click())
            assert fb_frames is not None, 'back from fullscreen must animate in fullscreen mode'
            assert fb_frames[-1]['transform'] == 'translateX(50%)', fb_frames[-1]
            fb_last_inset = inset_values(fb_frames[-1]['clipPath'])
            assert [(v, u) for v, u in fb_last_inset] == [(0.0, 'px'), (0.0, 'px'), (0.0, 'px'), (50.0, '%')], fb_frames[-1]
            assert [w['title'] for w in fb_swap['windows']] == ['Kit', 'Details'], [w['title'] for w in fb_swap['windows']]
            fb_child = fb_swap['windows'][1]
            fb_child_primary = next(a for a in fb_child['anims'] if a['fill'] == 'both' and a['frames'] and a['frames'][0]['clipPath'])
            assert fb_child_primary['easing'] == TRANSITION_EASING, fb_child_primary
            fb_behind = find_anim_containing(fb_swap['windows'][0]['anims'], 'translateX(-50%)')
            assert fb_behind is not None, fb_swap['windows'][0]['anims']
            assert fb_behind['duration'] == fb_child_primary['duration'] and fb_behind['easing'] == fb_child_primary['easing'], (fb_behind, fb_child_primary)
            mid_fb = fb_mid or fb_swap
            mid_fb_child = mid_fb['windows'][1]
            mid_fb_parent = mid_fb['windows'][0]
            mid_fb_child_primary = next(a for a in mid_fb_child['anims'] if a['fill'] == 'both' and a['frames'] and a['frames'][0]['clipPath'])
            mid_fb_behind = find_anim_containing(mid_fb_parent['anims'], 'translateX(-50%)')
            assert mid_fb_behind and mid_fb_behind['startTime'] is not None and mid_fb_child_primary['startTime'] is not None, (mid_fb_behind, mid_fb_child_primary)
            assert abs(mid_fb_behind['startTime'] - mid_fb_child_primary['startTime']) <= 1, (mid_fb_behind['startTime'], mid_fb_child_primary['startTime'])
            assert any(f['transform'] == 'translateX(0%)' for f in fb_behind['frames'] if f['transform']), fb_behind
            assert any(f['filter'] and 'brightness(1)' in f['filter'] for f in fb_behind['frames']), fb_behind
            wait_title(page, 'Kit')
            wait_settled(page)
            fs_scroll_after = page.evaluate("() => document.querySelector('.mb-window-content').scrollTop")
            assert abs(fs_scroll_after - fs_scroll_before) <= 2, ('UI.back restores scroll after fullscreen', fs_scroll_before, fs_scroll_after)
            results['transition_fullscreen_back'] = {
                'last': fb_frames[-1], 'behind': fb_behind, 'child': fb_child_primary,
                'scroll_before': fs_scroll_before, 'scroll_after': fs_scroll_after,
            }

            # Instant transition: no animation forward or back, one screen at once.
            page.evaluate("document.querySelector('[data-mb-id=\"openInstant\"]').scrollIntoView({block: 'center', behavior: 'instant'})")
            page.wait_for_timeout(200)
            inst_swap, inst_frames, _ = capture_swap(page, lambda: page.locator('[data-mb-id="openInstant"]').click())
            wait_title(page, 'Details')
            wait_settled(page)
            assert inst_frames is None, 'instant mode must not animate'
            assert all(not w['running'] for w in inst_swap['windows']), inst_swap
            assert len(inst_swap['windows']) == 1, inst_swap
            inst_back_swap, inst_back_frames, _ = capture_swap(page, lambda: page.evaluate("document.querySelector('[data-mb-id=\"goBack\"]').click()"))
            wait_title(page, 'Kit')
            wait_settled(page)
            assert inst_back_frames is None, 'instant back must not animate either'
            assert all(not w['running'] for w in inst_back_swap['windows']) and len(inst_back_swap['windows']) == 1, inst_back_swap
            results['transition_instant'] = {
                'animated': False, 'windows_seen': len(inst_swap['windows']),
                'back_animated': False, 'back_windows_seen': len(inst_back_swap['windows']),
            }

            # Bottom nav → settings uses its own fullscreen transition.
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

            # --- i18n: browser language auto-select + live switching (kit) ------------------
            i18n_context = browser.new_context(viewport=VIEWPORT, locale='ja-JP')
            ja_page = i18n_context.new_page()
            ja_errors = []
            ja_page.on('pageerror', lambda e: ja_errors.append(str(e)))
            ja_page.goto(BASE + '/web/?app=../examples/kit/manifest.json')
            ja_page.wait_for_selector('.app-root > .mb-window')
            wait_title(ja_page, 'キット')
            assert ja_page.locator('[data-mb-id="note"]').get_attribute('placeholder') == '残しておきたいことを書く'
            assert ja_page.locator('[data-mb-id="openSmooth"] .mb-label').inner_text() == 'スムーズ'
            assert ja_page.locator('[data-mb-id="language"] .mb-select-value').inner_text() == '日本語'
            assert ja_page.locator('[data-mb-id="langMessage"]').inner_text() == 'Wren の I18n.t も動いています。'
            assert ja_page.locator('[data-mb-id="navHome"] .mb-label').inner_text() == 'ホーム'
            assert ja_page.locator('[data-mb-id="toolbarSearch"]').count() == 1
            assert '昼までにリリースメモ' in ja_page.locator('.mb-chat-row').first.inner_text()
            ja_page.evaluate("() => { window.__i18nMarker = 'alive'; document.querySelector('.mb-window-content').scrollTop = 0; }")
            ja_page.wait_for_timeout(150)
            shoot(ja_page, 'kit-i18n-ja.png')
            # Localised strings follow navigation to another screen.
            ja_page.locator('[data-mb-id="navDetails"]').click()
            wait_title(ja_page, '詳細')
            wait_settled(ja_page)
            assert ja_page.locator('[data-mb-id="detailAlert"] .mb-label').inner_text() == 'アラート（スライドイン）'
            assert 'back' not in ja_page.locator('.mb-window-title').inner_text().lower()
            ja_page.locator('.mb-window-back').click()
            wait_title(ja_page, 'キット')
            wait_settled(ja_page)
            # Live switch through the select -> Wren I18n.setLocale('en').
            ja_page.locator('[data-mb-id="language"]').scroll_into_view_if_needed()
            ja_page.wait_for_timeout(150)
            ja_page.locator('[data-mb-id="language"]').click()
            ja_page.wait_for_selector('.mb-menu[role="listbox"]')
            menu_labels_ja = ja_page.locator('.mb-menu .mb-menu-item .mb-menu-label').all_inner_texts()
            assert menu_labels_ja == ['English', '日本語'], menu_labels_ja
            ja_page.locator('.mb-menu .mb-menu-item[data-mb-value="en"]').click()
            wait_title(ja_page, 'Kit')
            ja_page.wait_for_selector('.mb-menu', state='detached')
            ja_page.wait_for_timeout(120)
            assert ja_page.locator('[data-mb-id="langMessage"]').inner_text() == 'I18n.t works in Wren too.'
            assert ja_page.locator('[data-mb-id="note"]').get_attribute('placeholder') == 'Write something to keep'
            assert ja_page.locator('[data-mb-id="openSmooth"] .mb-label').inner_text() == 'Smooth'
            assert ja_page.locator('[data-mb-id="language"] .mb-select-value').inner_text() == 'English'
            assert ja_page.locator('[data-mb-id="navHome"] .mb-label').inner_text() == 'Home'
            assert ja_page.locator('[data-mb-id="language"]').get_attribute('aria-expanded') == 'false'
            assert ja_page.evaluate("() => window.__i18nMarker") == 'alive', 'locale switch must not reload the page'
            assert ja_page.locator('.mb-chat-row').first.inner_text().startswith('Can you send') or 'Can you send' in ja_page.locator('.mb-chat-row').first.inner_text()
            # And back to Japanese through the same control.
            ja_page.locator('[data-mb-id="language"]').click()
            ja_page.wait_for_selector('.mb-menu[role="listbox"]')
            menu_labels_en = ja_page.locator('.mb-menu .mb-menu-item .mb-menu-label').all_inner_texts()
            assert menu_labels_en == ['English', '日本語'], menu_labels_en
            ja_page.locator('.mb-menu .mb-menu-item[data-mb-value="ja"]').click()
            wait_title(ja_page, 'キット')
            ja_page.wait_for_selector('.mb-menu', state='detached')
            ja_page.wait_for_timeout(120)
            assert ja_page.locator('[data-mb-id="langMessage"]').inner_text() == 'Wren の I18n.t も動いています。'
            assert ja_page.locator('[data-mb-id="note"]').get_attribute('placeholder') == '残しておきたいことを書く'
            assert ja_errors == [], ja_errors
            results['i18n'] = {
                'auto_locale': 'ja-JP -> ja',
                'title_ja': 'キット',
                'title_en': 'Kit',
                'wren_t': True,
                'live_switch': True,
                'placeholder_ja': '残しておきたいことを書く',
                'menu_labels': menu_labels_ja,
                'page_reloaded': False,
            }
            i18n_context.close()

            # --- Platform & DOM: Clipboard, Download, Device, Location, Notify, DOM API ---
            plat_ctx = browser.new_context(
                viewport=VIEWPORT,
                permissions=['clipboard-read', 'clipboard-write', 'notifications'],
            )
            plat_page = plat_ctx.new_page()
            plat_errors = []
            plat_page.on('pageerror', lambda e: plat_errors.append('pageerror: ' + str(e)))
            plat_page.on('console', lambda m: plat_errors.append('console: ' + m.text) if m.type == 'error' else None)
            plat_page.goto(BASE + '/web/?app=../examples/platform-dom/manifest.json')
            plat_page.wait_for_selector('.app-root > .mb-window')
            assert plat_page.locator('.mb-window-title').inner_text() == 'Platform & DOM'
            assert_fullscreen(plat_page, 'platform-dom')
            shoot(plat_page, 'platform-dom.png')

            # Clipboard: real navigator.clipboard write and read, reported through App callbacks.
            plat_page.locator('[data-mb-id="clipText"]').fill('mosaicboard clipboard E2E')
            plat_page.locator('[data-mb-id="copyBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"clipStatus\"]').textContent === 'Copied to clipboard'", timeout=4000)
            clip_actual = plat_page.evaluate("async () => { try { return await navigator.clipboard.readText(); } catch (e) { return 'ERR:' + e; } }")
            assert clip_actual == 'mosaicboard clipboard E2E', clip_actual
            plat_page.locator('[data-mb-id="clipText"]').fill('')
            plat_page.locator('[data-mb-id="pasteBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"clipStatus\"]').textContent === 'Pasted from clipboard'", timeout=4000)
            assert plat_page.locator('[data-mb-id="clipText"]').input_value() == 'mosaicboard clipboard E2E'

            # Download: Blob + <a download> with a sanitised filename, and an URL download.
            plat_page.locator('[data-mb-id="downloadName"]').fill('../../evil:name?.txt')
            plat_page.locator('[data-mb-id="downloadContent"]').fill('download body E2E')
            with plat_page.expect_download() as dl_info:
                plat_page.locator('[data-mb-id="saveTextBtn"]').click()
            dl = dl_info.value
            assert dl.suggested_filename == 'evil_name_.txt', dl.suggested_filename
            with open(dl.path(), encoding='utf-8') as fh:
                assert fh.read() == 'download body E2E'
            with plat_page.expect_download() as dl_info2:
                plat_page.locator('[data-mb-id="saveUrlBtn"]').click()
            dl2 = dl_info2.value
            assert dl2.suggested_filename == 'downloaded-sample.txt', dl2.suggested_filename
            with open(dl2.path(), encoding='utf-8') as fh:
                assert 'mosaicboard sample file' in fh.read()
            assert plat_page.locator('[data-mb-id="downloadStatus"]').inner_text() == 'Downloading sample.txt'

            # Device: battery / network / device info JSON and network change events.
            plat_page.locator('[data-mb-id="batteryBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"batteryText\"]').textContent.startsWith('Battery: {')", timeout=4000)
            battery_json = json.loads(plat_page.locator('[data-mb-id="batteryText"]').inner_text()[len('Battery: '):])
            assert battery_json['supported'] is True, battery_json
            assert 0 <= battery_json['level'] <= 1, battery_json
            assert isinstance(battery_json['charging'], bool), battery_json
            assert 'chargingTime' in battery_json and 'dischargingTime' in battery_json

            plat_page.locator('[data-mb-id="networkBtn"]').click()
            network_json = json.loads(plat_page.locator('[data-mb-id="networkText"]').inner_text()[len('Network: '):])
            assert network_json['online'] is True, network_json
            for key in ['effectiveType', 'downlink', 'rtt', 'saveData']:
                assert key in network_json, network_json

            plat_page.locator('[data-mb-id="infoBtn"]').click()
            info_json = json.loads(plat_page.locator('[data-mb-id="infoText"]').inner_text()[len('Info: '):])
            assert 'HeadlessChrome' in info_json['userAgent'] or 'Chrome' in info_json['userAgent'], info_json
            assert info_json['viewportWidth'] == VIEWPORT['width'] and info_json['viewportHeight'] == VIEWPORT['height'], info_json
            assert info_json['screenWidth'] > 0 and info_json['screenHeight'] > 0
            assert info_json['devicePixelRatio'] >= 1
            assert isinstance(info_json['timezone'], str) and len(info_json['timezone']) > 0
            assert isinstance(info_json['platform'], str) and isinstance(info_json['language'], str)

            plat_page.locator('[data-mb-id="listenNetworkBtn"]').click()
            assert plat_page.locator('[data-mb-id="networkEventText"]').inner_text() == 'Network changes: listening'
            plat_page.evaluate("() => window.dispatchEvent(new Event('offline'))")
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"networkEventText\"]').textContent.includes('\\\"offline\\\"')", timeout=3000)
            offline_json = json.loads(plat_page.locator('[data-mb-id="networkEventText"]').inner_text()[len('Network event: '):])
            assert offline_json['event'] == 'offline', offline_json
            assert 'online' in offline_json and 'effectiveType' in offline_json
            plat_page.evaluate("() => navigator.connection && navigator.connection.dispatchEvent(new Event('change'))")
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"networkEventText\"]').textContent.includes('\\\"connectionchange\\\"')", timeout=3000)

            # Location: getters + assign/replace/open through the navigation hook (no real page change).
            plat_page.locator('[data-mb-id="refreshLocationBtn"]').click()
            assert plat_page.locator('[data-mb-id="locHref"]').inner_text().startswith('href: ' + BASE)
            assert '/web/' in plat_page.locator('[data-mb-id="locPath"]').inner_text()
            assert '?app=' in plat_page.locator('[data-mb-id="locSearch"]').inner_text()
            assert plat_page.locator('[data-mb-id="locHash"]').inner_text() == 'hash: '
            plat_page.evaluate("""() => {
                window.__navLog = [];
                window.mosaicboard.platform.setNavigateHook((req) => { window.__navLog.push(req); return false; });
            }""")
            before_url = plat_page.url
            plat_page.locator('[data-mb-id="locationTarget"]').fill('https://example.com/e2e-location')
            for btn in ['assignBtn', 'replaceBtn', 'openTabBtn', 'openSameBtn']:
                plat_page.locator(f'[data-mb-id="{btn}"]').click()
            nav_log = plat_page.evaluate("() => window.__navLog")
            assert [entry['action'] for entry in nav_log] == ['assign', 'replace', 'open', 'open'], nav_log
            assert all(entry['url'] == 'https://example.com/e2e-location' for entry in nav_log), nav_log
            assert nav_log[2]['newTab'] is True and nav_log[3]['newTab'] is False, nav_log
            # relative path resolves against the current page URL
            plat_page.locator('[data-mb-id="locationTarget"]').fill('/relative/path?x=1#h')
            plat_page.locator('[data-mb-id="assignBtn"]').click()
            nav_log = plat_page.evaluate("() => window.__navLog")
            assert nav_log[-1] == {'action': 'assign', 'url': BASE + '/relative/path?x=1#h', 'newTab': False}, nav_log[-1]
            assert plat_page.url == before_url, 'the navigation hook prevented a real page change'

            # Web notifications: permission, requestPermission result, show success callback.
            plat_page.locator('[data-mb-id="permissionBtn"]').click()
            perm_before = plat_page.locator('[data-mb-id="permissionText"]').inner_text()
            assert perm_before in ('Permission: default', 'Permission: denied', 'Permission: granted', 'Permission: unsupported'), perm_before
            plat_page.locator('[data-mb-id="requestPermissionBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"permissionText\"]').textContent === 'Permission: granted'", timeout=4000)
            # The result lands a tick after the permission itself: wait for it
            # instead of reading the label the instant the click returns.
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"notifyStatus\"]').textContent === 'Permission result: granted'", timeout=4000)
            plat_page.locator('[data-mb-id="notifyBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"notifyStatus\"]').textContent === 'Notification shown'", timeout=4000)

            # Dynamic DOM: every operation reflects into the real DOM with M3 styling.
            def dyn_children():
                return plat_page.evaluate("""() => [...document.querySelector('[data-mb-id="dynamicArea"]').children]
                    .map((el) => el.getAttribute('data-mb-id'))""")
            assert dyn_children() == ['initialItem'], dyn_children()
            plat_page.evaluate("""() => {
                window.__initialEl = document.querySelector('[data-mb-id="initialItem"]');
                window.__editableEl = document.querySelector('[data-mb-id="editableText"]');
            }""")

            plat_page.locator('[data-mb-id="createBtn"]').click()
            plat_page.wait_for_selector('[data-mb-id="dynamicArea"] > [data-mb-id="createdText"]')
            assert plat_page.locator('[data-mb-id="createdText"]').inner_text() == 'Created by DOM.create'
            assert plat_page.locator('[data-mb-id="createdText"]').get_attribute('data-mb-component') == 'text'
            assert 'Created and appended: createdText' in plat_page.locator('[data-mb-id="treeInfo"]').inner_text()
            assert dyn_children() == ['initialItem', 'createdText']

            plat_page.locator('[data-mb-id="prependBtn"]').click()
            plat_page.wait_for_selector('[data-mb-id="prepended"]')
            assert dyn_children() == ['prepended', 'initialItem', 'createdText'], dyn_children()
            assert plat_page.locator('[data-mb-id="prepended"]').inner_text() == 'Prepended (prepend)'

            plat_page.locator('[data-mb-id="insertBeforeBtn"]').click()
            plat_page.wait_for_selector('[data-mb-id="beforeBtn"]')
            assert dyn_children() == ['prepended', 'beforeBtn', 'initialItem', 'createdText'], dyn_children()
            before_style = plat_page.evaluate("""() => {
                const el = document.querySelector('[data-mb-id="beforeBtn"]');
                const r = el.getBoundingClientRect();
                const cs = getComputedStyle(el);
                return { cls: el.className, radius: parseFloat(el.style.borderRadius || cs.borderTopLeftRadius),
                         clip: el.style.clipPath,
                         height: r.height, width: r.width, text: el.textContent, tag: el.tagName };
            }""")
            assert 'mb-button' in before_style['cls'] and 'mb-button-tonal' in before_style['cls'], before_style
            assert before_style['tag'] == 'BUTTON' and before_style['text'] == 'Before initial', before_style
            # Widgets built by the DOM API are clipped to the smooth-corner path too.
            assert before_style['clip'].startswith('path("M '), before_style
            # M3 pill radius is capped at half of the long side for dynamically created buttons too.
            assert 0 < before_style['radius'] <= max(before_style['width'], before_style['height']) / 2 + 1.01, before_style
            assert before_style['radius'] < 999, before_style
            plat_page.locator('[data-mb-id="beforeBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"treeInfo\"]').textContent === 'beforeBtn clicked'", timeout=3000)

            plat_page.locator('[data-mb-id="domReplaceBtn"]').click()
            plat_page.wait_for_selector('[data-mb-id="replacedBadge"]')
            assert dyn_children() == ['replacedBadge', 'beforeBtn', 'initialItem', 'createdText'], dyn_children()
            assert plat_page.locator('[data-mb-id="prepended"]').count() == 0
            assert plat_page.locator('[data-mb-id="replacedBadge"]').inner_text() == 'Replaced badge'
            assert plat_page.locator('[data-mb-id="replacedBadge"]').get_attribute('data-mb-component') == 'badge'

            plat_page.locator('[data-mb-id="removeBtn"]').click()
            plat_page.wait_for_selector('[data-mb-id="createdText"]', state='detached')
            assert dyn_children() == ['replacedBadge', 'beforeBtn', 'initialItem'], dyn_children()

            plat_page.locator('[data-mb-id="inspectBtn"]').click()
            inspect_text = plat_page.locator('[data-mb-id="treeInfo"]').inner_text()
            assert 'exists(initialItem)=true' in inspect_text and 'parent=dynamicArea' in inspect_text, inspect_text
            assert 'children=["replacedBadge","beforeBtn","initialItem"]' in inspect_text, inspect_text

            plat_page.locator('[data-mb-id="clearBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"dynamicArea\"]').children.length === 0", timeout=3000)
            assert plat_page.evaluate("() => !window.__initialEl.isConnected")
            assert plat_page.locator('[data-mb-id="initialItem"]').count() == 0

            plat_page.locator('[data-mb-id="setContentBtn"]').click()
            plat_page.wait_for_selector('[data-mb-id="c2"]')
            assert dyn_children() == ['c1', 'c2'], dyn_children()
            assert plat_page.locator('[data-mb-id="c1"]').inner_text() == 'First (setContent)'
            assert plat_page.locator('[data-mb-id="c2"]').inner_text() == 'Second (setContent)'
            assert 'children: ["c1","c2"]' in plat_page.locator('[data-mb-id="treeInfo"]').inner_text()
            plat_page.locator('[data-mb-id="inspectBtn"]').click()
            assert 'exists(initialItem)=false' in plat_page.locator('[data-mb-id="treeInfo"]').inner_text()

            # Attributes: setAttr rebuilds the widget through the renderer, removeAttr restores it.
            plat_page.locator('[data-mb-id="setAttrBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"styleBtn\"]').classList.contains('mb-button-elevated')", timeout=3000)
            style_state = plat_page.evaluate("""() => {
                const el = document.querySelector('[data-mb-id="styleBtn"]');
                return { disabled: el.disabled, aria: el.getAttribute('aria-disabled'), cls: el.className };
            }""")
            assert style_state['disabled'] is True and style_state['aria'] == 'true', style_state
            assert style_state['cls'].count('mb-button-elevated') == 1, style_state
            assert plat_page.locator('[data-mb-id="attrInfo"]').inner_text() == 'variant=elevated disabled=true'
            plat_page.locator('[data-mb-id="removeAttrBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"styleBtn\"]').disabled === false", timeout=3000)
            assert plat_page.locator('[data-mb-id="attrInfo"]').inner_text() == 'variant=elevated disabled='
            # The event handler still works after the element was rebuilt by setAttr.
            plat_page.locator('[data-mb-id="styleBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"attrInfo\"]').textContent === 'styleBtn clicked while enabled'", timeout=3000)

            # Text updates: setText / getText reflect in the mounted DOM.
            plat_page.locator('[data-mb-id="textBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"editableText\"]').textContent === 'Updated text #1'", timeout=3000)
            assert plat_page.locator('[data-mb-id="textInfo"]').inner_text() == 'getText=Updated text #1'
            assert plat_page.evaluate("() => document.querySelector('[data-mb-id=\"editableText\"]') === window.__editableEl"), 'text updates preserve the DOM node'
            plat_page.locator('[data-mb-id="textBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"editableText\"]').textContent === 'Updated text #2'", timeout=3000)

            # Dynamic event binding: click and input handlers attached with DOM.on.
            plat_page.locator('[data-mb-id="addEventBtn"]').click()
            plat_page.wait_for_selector('[data-mb-id="dynOnBtn"]')
            assert plat_page.locator('[data-mb-id="dynEventStatus"]').inner_text() == 'Bound click and input'
            plat_page.locator('[data-mb-id="dynOnBtn"]').click()
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"dynEventStatus\"]').textContent === 'dynOnBtn clicked'", timeout=3000)
            plat_page.locator('[data-mb-id="dynOnInput"]').fill('hello')
            plat_page.wait_for_function(
                "document.querySelector('[data-mb-id=\"dynEventStatus\"]').textContent === 'input: hello'", timeout=3000)
            shoot(plat_page, 'platform-dom-dom.png')
            assert plat_errors == [], plat_errors
            results['platform_dom'] = {
                'clipboard': clip_actual,
                'downloads': [dl.suggested_filename, dl2.suggested_filename],
                'battery': battery_json,
                'network': network_json,
                'device_info_keys': sorted(info_json.keys()),
                'network_events': [offline_json['event'], 'connectionchange'],
                'navigation_hook': [entry['action'] for entry in nav_log],
                'notify': 'Notification shown',
                'dom_children_after_setContent': dyn_children(),
                'dynamic_button_radius': before_style['radius'],
                'attr_after_remove': plat_page.locator('[data-mb-id="attrInfo"]').inner_text(),
                'dynamic_events': 'input: hello',
            }
            plat_ctx.close()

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
