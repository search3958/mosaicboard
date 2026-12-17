// Browser bootstrap for the mosaicboard web runtime.
// Loads manifest.json -> main.ui + main.wren, starts Wren (wasm) and mounts
// the DOM renderer. Everything is served from the same origin; no CDN.

import { Logger } from '../core/logger.js';
import { createFetchLoader } from '../core/loader.js';
import { WrenEngine } from '../core/wren-engine.js';
import { MosaicRuntime } from '../core/runtime.js';
import { WebRenderer } from '../renderer/web/web-renderer.js';
import { createWebPlatform } from '../renderer/web/web-platform.js';

const DEFAULT_APP = '../examples/counter/manifest.json';
const params = new URLSearchParams(window.location.search);
const appParam = params.get('app') ?? DEFAULT_APP;
const appUrl = new URL(appParam, window.location.href).href;
const wasmUrl = new URL('../wren/dist/mosaicboard-wren.wasm', import.meta.url).href;

const container = document.getElementById('app-root');
const logger = new Logger({ level: 'info', scope: 'mosaicboard' });
const loader = createFetchLoader();
const renderer = new WebRenderer({ container });
const platform = createWebPlatform();
let engine = null;
let runtime = null;

function setupLauncher() {
  const toggle = document.querySelector('.launcher-toggle');
  const menu = document.querySelector('.demo-links');
  if (!toggle || !menu) return;
  const close = () => {
    menu.hidden = true;
    toggle.setAttribute('aria-expanded', 'false');
  };
  toggle.addEventListener('click', (event) => {
    event.stopPropagation();
    const open = menu.hidden;
    menu.hidden = !open;
    toggle.setAttribute('aria-expanded', String(open));
  });
  document.addEventListener('click', (event) => {
    if (!menu.hidden && !event.target.closest('.launcher')) close();
  });
  document.addEventListener('keydown', (event) => {
    if (event.key === 'Escape' && !menu.hidden) close();
  });
  for (const link of menu.querySelectorAll('a')) {
    if (link.getAttribute('href') === `?app=${appParam}`) link.setAttribute('aria-current', 'page');
  }
}

function showFatal(error) {
  // Fallback when the renderer itself could not be reached: same instant
  // error-coloured toast with a ~20-character summary as renderer.showError.
  const raw = error?.format ? error.format() : String(error?.message ?? error);
  const title = raw.split('\n')[0].split(' | ')[0].trim();
  const chars = Array.from(title);
  const summary = chars.length > 20 ? `${chars.slice(0, 20).join('')}…` : title;
  const toast = document.createElement('div');
  toast.className = 'mb-error-panel mb-error-toast';
  toast.setAttribute('role', 'alert');
  toast.setAttribute('data-mb-error-toast', '');
  toast.textContent = summary;
  document.body.appendChild(toast);
}

setupLauncher();

async function main() {
  try {
    engine = await WrenEngine.load(wasmUrl, {
      onOutput: (line) => logger.info(`System.print: ${line}`),
    });
    runtime = new MosaicRuntime({ loader, renderer, engine, logger, platform });
    await runtime.start(appUrl);
    window.mosaicboard = { runtime, renderer, engine, logger, platform, appUrl };
  } catch (error) {
    logger.error(error?.format ? error.format() : String(error?.stack ?? error));
    if (renderer && typeof renderer.showError === 'function') renderer.showError(error);
    else showFatal(error);
    window.mosaicboard = { runtime, renderer, engine, logger, platform, appUrl, fatalError: error };
  }
}

main();
