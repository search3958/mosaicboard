package dev.mosaicboard.runtime

/**
 * The Wren prelude: the UI API classes interpreted into module "main" before
 * main.wren. Generated from core/wren-engine.js (the web runtime's prelude) so
 * both hosts expose the same API; the Android-only AppLauncher class at the end
 * is bound by wren/bridge.c when built with MB_ANDROID=1.
 */
object WrenPrelude {
    val SOURCE: String = """
class UI {
  foreign static set(id, value)
  foreign static get(id)
  foreign static show(id)
  foreign static hide(id)
  foreign static navigate(screen)
  foreign static alert(message)
  foreign static log(message)
  foreign static back()
  foreign static canBack()
  foreign static toast_(message, action)

  // UI.toast(message) shows a snackbar; the optional second argument names a
  // method on the App that runs when the action is pressed.
  static toast(message) { toast_(message, null) }
  static toast(message, action) { toast_(message, action) }
  static snackbar(message) { toast_(message, null) }
  static snackbar(message, action) { toast_(message, action) }
}

class Storage {
  foreign static set(key, value)
  foreign static get(key)
  foreign static remove(key)
  foreign static clear()
}

class HTTP {
  foreign static get_(url, onSuccess, onError)
  static get(url, onSuccess) { get_(url, onSuccess, null) }
  static get(url, onSuccess, onError) { get_(url, onSuccess, onError) }
}

class I18n {
  foreign static locale_()
  foreign static setLocale_(locale)
  foreign static t_(key)
  foreign static has_(key)

  // Active locale tag, e.g. "ja".
  static locale { locale_() }
  // Switches language and re-localises the mounted screen.
  static setLocale(locale) { setLocale_(locale) }
  // Looks up a resource key, falling back to the default locale then the key.
  static t(key) { t_(key) }
  static has(key) { has_(key) }
}

class Clipboard {
  foreign static writeText_(text, onDone, onError)
  foreign static readText_(onSuccess, onError)

  // Copies text. onDone/onError are optional App method names.
  static writeText(text) { writeText_(text, null, null) }
  static writeText(text, onDone) { writeText_(text, onDone, null) }
  static writeText(text, onDone, onError) { writeText_(text, onDone, onError) }
  // Reads text; onSuccess receives the clipboard text.
  static readText(onSuccess) { readText_(onSuccess, null) }
  static readText(onSuccess, onError) { readText_(onSuccess, onError) }
}

class Download {
  foreign static saveText_(filename, content, mimeType)
  foreign static saveUrl_(url, filename)

  // Saves text content as a file (mimeType defaults from the extension).
  static saveText(filename, content) { saveText_(filename, content, null) }
  static saveText(filename, content, mimeType) { saveText_(filename, content, mimeType) }
  // Downloads a URL as a file (http, https or a manifest-relative URL).
  static saveUrl(url) { saveUrl_(url, null) }
  static saveUrl(url, filename) { saveUrl_(url, filename) }
}

class Device {
  foreign static battery_(onResult)
  foreign static network_()
  foreign static onNetworkChange_(callback)
  foreign static info_()

  // Calls onResult with a JSON string: supported, level, charging, chargingTime, dischargingTime.
  static battery(onResult) { battery_(onResult) }
  // Returns a JSON string: online, effectiveType, downlink, rtt, saveData, type.
  static network() { network_() }
  // Calls callback with a JSON string on online / offline / connection change.
  static onNetworkChange(callback) { onNetworkChange_(callback) }
  // Returns a JSON string: userAgent, platform, language, screenWidth, screenHeight,
  // viewportWidth, viewportHeight, devicePixelRatio, timezone.
  static info() { info_() }
}

class Location {
  foreign static href_()
  foreign static pathname_()
  foreign static search_()
  foreign static hash_()
  foreign static assign_(url)
  foreign static replace_(url)
  foreign static open_(url, newTab)

  static href() { href_() }
  static pathname() { pathname_() }
  static search() { search_() }
  static hash() { hash_() }
  // Navigates the current page (adds a history entry).
  static assign(url) { assign_(url) }
  // Navigates the current page, replacing the history entry.
  static replace(url) { replace_(url) }
  // Opens a URL in the current tab (newTab false) or a new tab (newTab true).
  static open(url) { open_(url, "") }
  static open(url, newTab) {
    var flag = ""
    if (newTab is Bool) {
      flag = newTab ? "true" : "false"
    } else if (newTab != null) {
      Fiber.abort("Location.open: expected a boolean for newTab, got another type")
    }
    open_(url, flag)
  }
}

class Notify {
  foreign static permission_()
  foreign static requestPermission_(onResult)
  foreign static show_(title, body, icon, onDone, onError)

  // Returns "default", "granted", "denied" or "unsupported".
  static permission() { permission_() }
  // Asks for permission; onResult receives the new permission string.
  static requestPermission(onResult) { requestPermission_(onResult) }
  // Shows a Web notification. onDone/onError are optional App method names.
  static show(title) { show_(title, "", null, null, null) }
  static show(title, body) { show_(title, body, null, null, null) }
  static show(title, body, icon) { show_(title, body, icon, null, null) }
  static show(title, body, icon, onDone) { show_(title, body, icon, onDone, null) }
  static show(title, body, icon, onDone, onError) { show_(title, body, icon, onDone, onError) }
}

class DOM {
  foreign static create_(tag, id)
  foreign static createFromXml_(xml)
  foreign static append_(parentId, idOrXml)
  foreign static prepend_(parentId, idOrXml)
  foreign static insertBefore_(parentId, refId, idOrXml)
  foreign static replace_(targetId, idOrXml)
  foreign static remove_(id)
  foreign static clear_(parentId)
  foreign static setContent_(parentId, xml)
  foreign static setAttr_(id, key, value)
  foreign static getAttr_(id, key)
  foreign static removeAttr_(id, key)
  foreign static setText_(id, text)
  foreign static getText_(id)
  foreign static exists_(id)
  foreign static children_(parentId)
  foreign static parent_(id)
  foreign static on_(id, eventName, callback)

  // Creates a detached element with the given component tag and id; returns the id.
  static create(tag, id) { create_(tag, id) }
  // Parses a single XML element (with an id attribute) into a detached node; returns its id.
  static createFromXml(xml) { createFromXml_(xml) }
  // Appends an existing id (created node or element) or an XML fragment to parentId.
  static append(parentId, idOrXml) { append_(parentId, idOrXml) }
  static prepend(parentId, idOrXml) { prepend_(parentId, idOrXml) }
  static insertBefore(parentId, refId, idOrXml) { insertBefore_(parentId, refId, idOrXml) }
  static replace(targetId, idOrXml) { replace_(targetId, idOrXml) }
  static remove(id) { remove_(id) }
  static clear(parentId) { clear_(parentId) }
  // Replaces all children of parentId with the given XML fragment.
  static setContent(parentId, xml) { setContent_(parentId, xml) }
  static setAttr(id, key, value) {
    if (value is String) {
      setAttr_(id, key, value)
    } else if ((value is Num) || (value is Bool)) {
      setAttr_(id, key, value.toString)
    } else {
      Fiber.abort("DOM.setAttr: value must be a string, number or boolean")
    }
  }
  static getAttr(id, key) { getAttr_(id, key) }
  static removeAttr(id, key) { removeAttr_(id, key) }
  static setText(id, text) {
    if (text is String) {
      setText_(id, text)
    } else if ((text is Num) || (text is Bool)) {
      setText_(id, text.toString)
    } else {
      Fiber.abort("DOM.setText: text must be a string, number or boolean")
    }
  }
  static getText(id) { getText_(id) }
  static exists(id) { exists_(id) }
  static children(parentId) { children_(parentId) }
  static parent(id) { parent_(id) }
  // Binds a Wren method name to a DOM event (click, change, input, ...).
  static on(id, eventName, callback) { on_(id, eventName, callback) }
}

class AppLauncher {
  foreign static openPackage_(package)
  foreign static canOpenPackage_(package)
  foreign static openIntent_(uri, package)
  foreign static packageName_()

  // Launches an installed app by package name (e.g. "com.android.settings").
  static openPackage(package) { openPackage_(package) }
  // True when an app with that package name is installed and launchable.
  static canOpenPackage(package) { canOpenPackage_(package) }
  // Opens a URI in the app that handles it; pass a package to force one app.
  static openIntent(uri) { openIntent_(uri, "") }
  static openIntent(uri, package) { openIntent_(uri, package) }
  // This application's own package name.
  static packageName() { packageName_() }
}

""".trimIndent()
}
