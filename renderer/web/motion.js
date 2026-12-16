// Motion helpers for the web renderer.
//
// Everything the user feels as "smooth" lives here: the container transform
// between screens, height collapse for show/hide, text crossfades, control
// feedback and the small spring pops. All of it uses the Web Animations API so
// animations can be inspected (`getAnimations()`), cancelled on teardown and
// skipped when the user prefers reduced motion.

export const DURATION = Object.freeze({
  fast: 140,
  control: 180,
  standard: 280,
  transform: 380,
  collapse: 240,
  menu: 200,
});

export const EASING = Object.freeze({
  standard: 'cubic-bezier(0.2, 0, 0, 1)',
  emphasizedIn: 'cubic-bezier(0.05, 0.7, 0.1, 1)',
  emphasizedOut: 'cubic-bezier(0.3, 0, 0.8, 0.15)',
  spring: 'cubic-bezier(0.34, 1.4, 0.64, 1)',
});

function mediaQuery() {
  return typeof matchMedia === 'function' ? matchMedia('(prefers-reduced-motion: reduce)') : null;
}

/** True when the user asked the OS to reduce motion. */
export function prefersReducedMotion() {
  const query = mediaQuery();
  return Boolean(query && query.matches);
}

/**
 * Runs a WAAPI animation unless reduced motion is requested.
 * Returns the Animation, or null when nothing was animated.
 */
export function animate(element, keyframes, options = {}) {
  if (!element || typeof element.animate !== 'function') return null;
  if (prefersReducedMotion()) return null;
  try {
    return element.animate(keyframes, { fill: 'none', ...options });
  } catch {
    return null;
  }
}

/** Resolves when the animation finishes (or immediately when there is none). */
export function finished(animation) {
  if (!animation || !animation.finished) return Promise.resolve();
  return animation.finished.catch(() => {});
}

/** Runs `callback` only when the animation really completed (not cancelled). */
function onFinish(animation, callback) {
  if (!animation || !animation.finished) {
    callback();
    return;
  }
  animation.finished.then(callback).catch(() => {});
}

function rectOf(element) {
  const r = element.getBoundingClientRect();
  return { x: r.x, y: r.y, width: r.width, height: r.height };
}

function viewport() {
  return {
    width: globalThis.innerWidth ?? 1024,
    height: globalThis.innerHeight ?? 768,
  };
}

/** A scrim element that darkens what is behind a transformed surface. */
export function createScrim(doc) {
  const scrim = doc.createElement('div');
  scrim.className = 'mb-scrim';
  scrim.setAttribute('aria-hidden', 'true');
  scrim.hidden = false;
  scrim.style.opacity = '0';
  return scrim;
}

/**
 * Container transform, opening direction: the new screen starts as the exact
 * rectangle of the pressed button / list item and grows into the full window
 * while the scrim darkens behind it.
 *
 * The geometry is animated through left/top/width/height (not a scale) so the
 * content inside is clipped and re-laid out instead of being squashed.
 */
export function transformIn(windowEl, { origin, scrim = null } = {}) {
  if (!windowEl) return null;
  if (!origin || prefersReducedMotion()) {
    if (scrim) return fade(scrim, [0, 0.32], DURATION.fast);
    return fade(windowEl, [0.6, 1], DURATION.fast);
  }
  const view = viewport();
  const from = origin.rect ?? origin;
  const radius = Math.min(origin.radius ?? 20, 32);
  const startLeft = Math.max(0, from.x);
  const startTop = Math.max(0, from.y);
  const startWidth = Math.max(24, Math.min(from.width, view.width));
  const startHeight = Math.max(24, Math.min(from.height, view.height));

  windowEl.classList.add('mb-transform-running');
  const windowAnimation = animate(windowEl, [
    {
      left: `${startLeft}px`,
      top: `${startTop}px`,
      width: `${startWidth}px`,
      height: `${startHeight}px`,
      borderRadius: `${radius}px`,
      boxShadow: '0 18px 48px rgba(0, 0, 0, 0.28)',
      opacity: 1,
    },
    {
      left: '0px',
      top: '0px',
      width: `${view.width}px`,
      height: `${view.height}px`,
      borderRadius: '0px',
      boxShadow: '0 0 0 rgba(0, 0, 0, 0)',
      opacity: 1,
    },
  ], { duration: DURATION.transform, easing: EASING.emphasizedIn });

  const content = windowEl.querySelector('.mb-window-content');
  if (content) {
    animate(content, [
      { opacity: 0.15, transform: 'translateY(6px)' },
      { opacity: 1, transform: 'none' },
    ], { duration: DURATION.standard, delay: 120, easing: EASING.standard });
  }
  if (scrim) fade(scrim, [0, 0.32], DURATION.standard);

  finished(windowAnimation).then(() => windowEl.classList.remove('mb-transform-running'));
  return windowAnimation;
}

/**
 * Container transform, closing direction: the current screen shrinks back into
 * the rectangle the user originally pressed. Await it before swapping screens.
 */
export async function transformOut(windowEl, { origin, scrim = null } = {}) {
  if (!windowEl) return;
  if (scrim) fade(scrim, [Number(scrim.style.opacity || 0), 0.32], DURATION.fast);
  if (!origin || prefersReducedMotion()) {
    await finished(fade(windowEl, [1, 0], DURATION.fast));
    return;
  }
  const view = viewport();
  const to = origin.rect ?? origin;
  const radius = Math.min(origin.radius ?? 20, 32);
  windowEl.classList.add('mb-transform-running');
  const content = windowEl.querySelector('.mb-window-content');
  const contentAnimation = content
    ? animate(content, [{ opacity: 1 }, { opacity: 0.1 }], { duration: DURATION.fast, easing: EASING.standard })
    : null;
  const windowAnimation = animate(windowEl, [
    {
      left: '0px',
      top: '0px',
      width: `${view.width}px`,
      height: `${view.height}px`,
      borderRadius: '0px',
    },
    {
      left: `${Math.max(0, to.x)}px`,
      top: `${Math.max(0, to.y)}px`,
      width: `${Math.max(24, to.width)}px`,
      height: `${Math.max(24, to.height)}px`,
      borderRadius: `${radius}px`,
      opacity: 0.85,
    },
  ], { duration: DURATION.standard + 40, easing: EASING.emphasizedOut });
  if (!windowAnimation) {
    windowEl.classList.remove('mb-transform-running');
    await finished(contentAnimation);
    return;
  }
  await finished(windowAnimation);
  windowEl.classList.remove('mb-transform-running');
}

/** Simple opacity helper (scrims, fades). */
export function fade(element, [from, to], duration = DURATION.fast) {
  if (!element) return null;
  if (prefersReducedMotion()) {
    element.style.opacity = String(to);
    return null;
  }
  return animate(element, [{ opacity: from }, { opacity: to }], {
    duration,
    easing: EASING.standard,
  });
}

/**
 * Swaps text in place with a short fade-and-rise, so a value that changes never
 * snaps. `host` keeps holding only the new text (no ghost nodes), which keeps
 * the DOM readable for tests and assistive technology.
 */
export function fadeTextChange(host, apply, { duration = DURATION.fast + 40 } = {}) {
  if (!host) {
    apply();
    return null;
  }
  apply();
  return animate(host, [
    { opacity: 0.15, transform: 'translateY(3px)' },
    { opacity: 1, transform: 'none' },
  ], { duration, easing: EASING.standard });
}

function measureHeight(element) {
  const previous = element.style.height;
  element.style.height = 'auto';
  const height = element.getBoundingClientRect().height;
  element.style.height = previous;
  return height;
}

/** Stops a running show/hide animation and removes its inline sizing. */
function cancelVisibilityAnimation(element) {
  const animation = element._mbVisibilityAnimation;
  if (animation) {
    element._mbVisibilityAnimation = null;
    try { animation.cancel(); } catch { /* ignore */ }
  }
  element.style.height = '';
  element.classList.remove('mb-collapsing');
}

/**
 * Reveals an element by animating its height from 0 and fading its content in.
 * `content` is faded separately when provided (e.g. an accordion body wrapper).
 * Calling it again while a hide is still running cancels that hide.
 */
export function expand(element, { content = null, duration = DURATION.collapse } = {}) {
  if (!element) return null;
  cancelVisibilityAnimation(element);
  element.hidden = false;
  if (prefersReducedMotion()) return null;
  const height = measureHeight(element);
  element.classList.add('mb-collapsing');
  element.style.height = '0px';
  const animation = animate(element, [
    { height: '0px' },
    { height: `${height}px` },
  ], { duration, easing: EASING.emphasizedIn });
  if (content) {
    animate(content, [
      { opacity: 0, transform: 'translateY(-4px)' },
      { opacity: 1, transform: 'none' },
    ], { duration, delay: 40, easing: EASING.standard });
  }
  element._mbVisibilityAnimation = animation;
  onFinish(animation, () => {
    if (element._mbVisibilityAnimation !== animation) return;
    element._mbVisibilityAnimation = null;
    element.style.height = '';
    element.classList.remove('mb-collapsing');
  });
  return animation;
}

/** Collapses an element's height to 0 and hides it once the animation is done. */
export function collapse(element, { content = null, duration = DURATION.collapse } = {}) {
  if (!element) return null;
  cancelVisibilityAnimation(element);
  if (element.hidden || prefersReducedMotion()) {
    element.hidden = true;
    return null;
  }
  const height = element.getBoundingClientRect().height;
  element.classList.add('mb-collapsing');
  const animation = animate(element, [
    { height: `${height}px` },
    { height: '0px' },
  ], { duration, easing: EASING.emphasizedOut });
  if (content) {
    animate(content, [{ opacity: 1 }, { opacity: 0 }], { duration: DURATION.fast, easing: EASING.standard });
  }
  element._mbVisibilityAnimation = animation;
  onFinish(animation, () => {
    if (element._mbVisibilityAnimation !== animation) return;
    element._mbVisibilityAnimation = null;
    element.hidden = true;
    element.style.height = '';
    element.classList.remove('mb-collapsing');
  });
  return animation;
}

/** A quick spring pop, used when a control turns on. */
export function pop(element, { from = 0.72, duration = DURATION.control } = {}) {
  return animate(element, [
    { transform: `scale(${from})` },
    { transform: 'scale(1.08)', offset: 0.6 },
    { transform: 'scale(1)' },
  ], { duration: duration + 60, easing: EASING.spring });
}

/** Expands a ripple circle from the pointer position inside `element`. */
export function ripple(element, event, { color = 'currentColor' } = {}) {
  if (!element || prefersReducedMotion()) return null;
  const doc = element.ownerDocument;
  const rect = element.getBoundingClientRect();
  const size = Math.max(rect.width, rect.height) * 1.4;
  const x = event && typeof event.clientX === 'number' && event.clientX > 0
    ? event.clientX - rect.left
    : rect.width / 2;
  const y = event && typeof event.clientY === 'number' && event.clientY > 0
    ? event.clientY - rect.top
    : rect.height / 2;
  const dot = doc.createElement('span');
  dot.className = 'mb-ripple';
  dot.style.width = `${size}px`;
  dot.style.height = `${size}px`;
  dot.style.left = `${x - size / 2}px`;
  dot.style.top = `${y - size / 2}px`;
  dot.style.background = color;
  element.appendChild(dot);
  const animation = animate(dot, [
    { transform: 'scale(0)', opacity: 0.22 },
    { transform: 'scale(1)', opacity: 0 },
  ], { duration: 460, easing: EASING.standard });
  finished(animation).then(() => dot.remove());
  return animation;
}

/** Animates a check mark path (stroke-dashoffset) when a checkbox turns on. */
export function drawCheck(pathElement, duration = 220) {
  if (!pathElement) return null;
  let length = 24;
  try {
    length = pathElement.getTotalLength() || 24;
  } catch {
    length = 24;
  }
  pathElement.style.strokeDasharray = `${length}`;
  pathElement.style.strokeDashoffset = `${length}`;
  const animation = animate(pathElement, [
    { strokeDashoffset: length },
    { strokeDashoffset: 0 },
  ], { duration, easing: EASING.emphasizedIn });
  if (!animation) {
    pathElement.style.strokeDashoffset = '0';
    return null;
  }
  // WAAPI does not keep the final value (fill: none), so the drawn state is
  // written in CSS once the animation is over.
  onFinish(animation, () => { pathElement.style.strokeDashoffset = '0'; });
  return animation;
}

/** Runs `apply` on each element with a small stagger (menus, FAB actions). */
export function stagger(elements, apply, { step = 40, duration = DURATION.control } = {}) {
  const list = Array.from(elements ?? []);
  list.forEach((element, index) => {
    apply(element, index);
    animate(element, [
      { opacity: 0, transform: 'translateY(6px) scale(0.94)' },
      { opacity: 1, transform: 'none' },
    ], { duration, delay: index * step, easing: EASING.spring });
  });
}

export { rectOf };
