// mosaicboard — C bridge between the official Wren VM (compiled to WebAssembly)
// and the JavaScript runtime.
//
// The bridge owns the WrenVM, binds the `UI` foreign static methods declared in
// the prelude, and forwards every call to the host through `env` imports.
// Keep this file small: policy (state, UI tree, errors) lives in JavaScript.

#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <stdint.h>

#include "wren.h"
#include "wren_vm.h"

#define MB_EXPORT __attribute__((visibility("default"))) __attribute__((used))
#define MB_IMPORT __attribute__((import_module("env"), import_name("mb_host_output")))
#define MB_IMPORT2(name) __attribute__((import_module("env"), import_name(name)))

MB_IMPORT2("mb_host_output") extern void mb_host_output(const char* ptr, int len);
MB_IMPORT2("mb_host_error") extern void mb_host_error(int type, const char* module, int module_len,
                                                      int line, const char* message, int message_len);
MB_IMPORT2("mb_host_ui") extern int mb_host_ui(int op, const char* a, int a_len,
                                               const char* b, int b_len,
                                               const char* kind, int kind_len,
                                               char* out, int out_cap);
MB_IMPORT2("mb_host_http") extern int mb_host_http(const char* url, int url_len,
                                                   const char* ok, int ok_len,
                                                   const char* err, int err_len,
                                                   char* out, int out_cap);
MB_IMPORT2("mb_host_web") extern int mb_host_web(int op,
                                                 const char* a, int a_len,
                                                 const char* b, int b_len,
                                                 const char* c, int c_len,
                                                 const char* d, int d_len,
                                                 const char* e, int e_len,
                                                 char* out, int out_cap);

/* Values travelling from JS back into Wren (UI.get, DOM.getText, ...) land in
   this fixed buffer. 32 KiB was too small for text tools: a CSS / JSON / Markdown
   editor reads the whole field through UI.get, so the cap is 1 MiB. */
#define MB_OUT_CAP 1048576
static char out_buf[MB_OUT_CAP];

static WrenVM* vm = NULL;
static WrenHandle* app_ctor = NULL;
static WrenHandle* app_instance = NULL;

// Signature cache for event method call handles. Bounded so a runaway caller
// cannot grow it without limit; overflow handles are released right away.
#define MB_HANDLE_CACHE 64
static struct {
  char signature[160];
  WrenHandle* handle;
} handle_cache[MB_HANDLE_CACHE];
static int handle_cache_count = 0;

static void release_handles(void)
{
  if (vm == NULL) return;
  for (int i = 0; i < handle_cache_count; i++)
  {
    if (handle_cache[i].handle != NULL) wrenReleaseHandle(vm, handle_cache[i].handle);
    handle_cache[i].handle = NULL;
  }
  handle_cache_count = 0;
  if (app_instance != NULL) { wrenReleaseHandle(vm, app_instance); app_instance = NULL; }
  if (app_ctor != NULL) { wrenReleaseHandle(vm, app_ctor); app_ctor = NULL; }
}

// --- Wren configuration callbacks -------------------------------------------------

static void* reallocateFn(void* memory, size_t new_size, void* user_data)
{
  (void)user_data;
  if (new_size == 0)
  {
    free(memory);
    return NULL;
  }
  return realloc(memory, new_size);
}

static void writeFn(WrenVM* wren, const char* text)
{
  (void)wren;
  if (text == NULL) return;
  mb_host_output(text, (int)strlen(text));
}

static void errorFn(WrenVM* wren, WrenErrorType type, const char* module, int line,
                    const char* message)
{
  (void)wren;
  mb_host_error((int)type,
                module != NULL ? module : "", module != NULL ? (int)strlen(module) : 0,
                line,
                message != NULL ? message : "", message != NULL ? (int)strlen(message) : 0);
}

// --- UI API foreign methods -------------------------------------------------------

static void abort_with(WrenVM* wren, const char* message)
{
  wrenSetSlotBytes(wren, 0, message, strlen(message));
  wrenAbortFiber(wren, 0);
}

static void abort_usage(WrenVM* wren, const char* api, const char* expected, const char* got)
{
  char message[256];
  snprintf(message, sizeof(message), "UI.%s: expected %s, got %s", api, expected, got);
  abort_with(wren, message);
}

static int require_string(WrenVM* wren, int slot, const char* api, const char** out)
{
  int len = 0;
  if (wrenGetSlotType(wren, slot) != WREN_TYPE_STRING)
  {
    abort_usage(wren, api, "a string", "another type");
    return -1;
  }
  *out = wrenGetSlotBytes(wren, slot, &len);
  return len;
}

// Feeds host output back to Wren. Returns 1 on success, 0 if the fiber was aborted.
static int finish_ui_call(WrenVM* wren, int result, int write_back)
{
  if (result < 0)
  {
    if (result <= -MB_OUT_CAP) out_buf[MB_OUT_CAP - 1] = '\0';
    abort_with(wren, out_buf);
    return 0;
  }
  if (write_back)
  {
    if (result > MB_OUT_CAP - 1) result = MB_OUT_CAP - 1;
    out_buf[result] = '\0';
    wrenSetSlotBytes(wren, 0, out_buf, (size_t)result);
  }
  return 1;
}

static void ui_set(WrenVM* wren)
{
  const char *id = NULL, *value = NULL, *kind = "";
  int id_len = require_string(wren, 1, "set", &id);
  if (id_len < 0) return; // aborted
  int value_len = 0;

  WrenType value_type = wrenGetSlotType(wren, 2);
  if (value_type == WREN_TYPE_STRING)
  {
    value = wrenGetSlotBytes(wren, 2, &value_len);
    kind = "string";
  }
  else if (value_type == WREN_TYPE_NUM)
  {
    double number = wrenGetSlotDouble(wren, 2);
    value_len = snprintf(out_buf, sizeof(out_buf), "%.17g", number);
    value = out_buf;
    kind = "number";
  }
  else if (value_type == WREN_TYPE_BOOL)
  {
    value = wrenGetSlotBool(wren, 2) ? "true" : "false";
    value_len = (int)strlen(value);
    kind = "bool";
  }
  else
  {
    abort_usage(wren, "set", "a string, number or boolean value", "another type");
    return;
  }

  char value_copy[64];
  // `out_buf` may hold the formatted number, and is also the host's output buffer.
  // Copy the number text out before the call overwrites it.
  if (value == out_buf)
  {
    if (value_len >= (int)sizeof(value_copy)) value_len = (int)sizeof(value_copy) - 1;
    memcpy(value_copy, out_buf, (size_t)value_len);
    value_copy[value_len] = '\0';
    value = value_copy;
  }
  out_buf[0] = '\0';
  int r = mb_host_ui(0, id, id_len, value, value_len, kind, (int)strlen(kind), out_buf, MB_OUT_CAP);
  finish_ui_call(wren, r, 0);
}

static void ui_get_string(WrenVM* wren, int op, const char* api, int write_back)
{
  const char* id = NULL;
  int id_len = require_string(wren, 1, api, &id);
  if (id_len < 0) return;
  out_buf[0] = '\0';
  int r = mb_host_ui(op, id, id_len, "", 0, "", 0, out_buf, MB_OUT_CAP);
  finish_ui_call(wren, r, write_back);
}

static void ui_get(WrenVM* wren) { ui_get_string(wren, 1, "get", 1); }
static void ui_show(WrenVM* wren) { ui_get_string(wren, 2, "show", 0); }
static void ui_hide(WrenVM* wren) { ui_get_string(wren, 3, "hide", 0); }
static void ui_navigate(WrenVM* wren) { ui_get_string(wren, 4, "navigate", 0); }
static void ui_alert(WrenVM* wren) { ui_get_string(wren, 5, "alert", 0); }
static void ui_log(WrenVM* wren) { ui_get_string(wren, 6, "log", 0); }

static void ui_back(WrenVM* wren)
{
  out_buf[0] = '\0';
  int r = mb_host_ui(7, "", 0, "", 0, "", 0, out_buf, MB_OUT_CAP);
  finish_ui_call(wren, r, 0);
}

static void ui_can_back(WrenVM* wren)
{
  out_buf[0] = '\0';
  int r = mb_host_ui(8, "", 0, "", 0, "", 0, out_buf, MB_OUT_CAP);
  if (r < 0)
  {
    finish_ui_call(wren, r, 0);
    return;
  }
  wrenSetSlotBool(wren, 0, out_buf[0] == 't');
}

// UI.toast_(message, action) — the action is a Wren method name or null.
static void ui_toast(WrenVM* wren)
{
  const char* message = NULL;
  int message_len = require_string(wren, 1, "toast", &message);
  if (message_len < 0) return;

  const char* action = "";
  int action_len = 0;
  WrenType action_type = wrenGetSlotType(wren, 2);
  if (action_type == WREN_TYPE_STRING)
  {
    action = wrenGetSlotBytes(wren, 2, &action_len);
  }
  else if (action_type != WREN_TYPE_NULL)
  {
    abort_usage(wren, "toast", "a method name or null for the action", "another type");
    return;
  }

  out_buf[0] = '\0';
  int r = mb_host_ui(9, message, message_len, action, action_len, "", 0, out_buf, MB_OUT_CAP);
  finish_ui_call(wren, r, 0);
}

// Storage.set(key, value) — same value kinds as UI.set.
static void storage_set(WrenVM* wren)
{
  const char* key = NULL;
  int key_len = require_string(wren, 1, "Storage.set", &key);
  if (key_len < 0) return;

  const char* value = NULL;
  int value_len = 0;
  const char* kind = "";
  char value_copy[64];
  WrenType value_type = wrenGetSlotType(wren, 2);
  if (value_type == WREN_TYPE_STRING)
  {
    value = wrenGetSlotBytes(wren, 2, &value_len);
    kind = "string";
  }
  else if (value_type == WREN_TYPE_NUM)
  {
    double number = wrenGetSlotDouble(wren, 2);
    value_len = snprintf(value_copy, sizeof(value_copy), "%.17g", number);
    value = value_copy;
    kind = "number";
  }
  else if (value_type == WREN_TYPE_BOOL)
  {
    value = wrenGetSlotBool(wren, 2) ? "true" : "false";
    value_len = (int)strlen(value);
    kind = "bool";
  }
  else
  {
    abort_usage(wren, "Storage.set", "a string, number or boolean value", "another type");
    return;
  }

  out_buf[0] = '\0';
  int r = mb_host_ui(10, key, key_len, value, value_len, kind, (int)strlen(kind), out_buf, MB_OUT_CAP);
  finish_ui_call(wren, r, 0);
}

static void storage_get(WrenVM* wren) { ui_get_string(wren, 11, "Storage.get", 1); }
static void storage_remove(WrenVM* wren) { ui_get_string(wren, 12, "Storage.remove", 0); }

// I18n: resource-based localisation. locale() and t(key) return strings;
// setLocale(locale) switches the catalog; has(key) reports whether a key exists.
static void i18n_locale(WrenVM* wren)
{
  out_buf[0] = '\0';
  int r = mb_host_ui(14, "", 0, "", 0, "", 0, out_buf, MB_OUT_CAP);
  finish_ui_call(wren, r, 1);
}

static void i18n_set_locale(WrenVM* wren) { ui_get_string(wren, 15, "I18n.setLocale", 0); }
static void i18n_t(WrenVM* wren) { ui_get_string(wren, 16, "I18n.t", 1); }

static void i18n_has(WrenVM* wren)
{
  const char* key = NULL;
  int key_len = require_string(wren, 1, "I18n.has", &key);
  if (key_len < 0) return;
  out_buf[0] = '\0';
  int r = mb_host_ui(17, key, key_len, "", 0, "", 0, out_buf, MB_OUT_CAP);
  if (r < 0)
  {
    finish_ui_call(wren, r, 0);
    return;
  }
  wrenSetSlotBool(wren, 0, out_buf[0] == 't');
}

static void storage_clear(WrenVM* wren)
{
  out_buf[0] = '\0';
  int r = mb_host_ui(13, "", 0, "", 0, "", 0, out_buf, MB_OUT_CAP);
  finish_ui_call(wren, r, 0);
}

// --- Web / platform API (Clipboard, Download, Device, Location, Notify, DOM) ------
//
// Every new foreign method funnels through mb_host_web(op, a..e, out, outCap).
// The argument policy (required vs nullable string, value kinds) lives here so
// JavaScript receives plain strings; validation and behaviour live in
// core/runtime.js and core/platform.js.

static int web_arg(WrenVM* wren, int slot, const char* api, int required,
                   const char** out, int* out_len)
{
  WrenType type = wrenGetSlotType(wren, slot);
  if (type == WREN_TYPE_STRING)
  {
    *out = wrenGetSlotBytes(wren, slot, out_len);
    return 1;
  }
  if (type == WREN_TYPE_NULL && !required)
  {
    *out = "";
    *out_len = 0;
    return 1;
  }
  char message[256];
  snprintf(message, sizeof(message), "%s: expected %s, got another type",
           api, required ? "a string" : "a string or null");
  abort_with(wren, message);
  return 0;
}

// return_kind: 0 = void, 1 = string result, 2 = boolean result.
static void web_invoke(WrenVM* wren, int op, const char* args[5], const int lens[5], int return_kind)
{
  const char* a = args[0];
  const char* b = args[1];
  const char* c = args[2];
  const char* d = args[3];
  const char* e = args[4];
  out_buf[0] = '\0';
  int r = mb_host_web(op,
                      a != NULL ? a : "", lens[0],
                      b != NULL ? b : "", lens[1],
                      c != NULL ? c : "", lens[2],
                      d != NULL ? d : "", lens[3],
                      e != NULL ? e : "", lens[4],
                      out_buf, MB_OUT_CAP);
  if (r < 0)
  {
    finish_ui_call(wren, r, 0);
    return;
  }
  if (return_kind == 1)
  {
    finish_ui_call(wren, r, 1);
  }
  else if (return_kind == 2)
  {
    wrenSetSlotBool(wren, 0, out_buf[0] == 't');
  }
}

// Collects `count` arguments (slots 1..count); the first `required` must be
// strings, the rest may be strings or null.
static int web_collect(WrenVM* wren, const char* api, int count, int required,
                       const char* args[5], int lens[5])
{
  for (int i = 0; i < 5; i++)
  {
    args[i] = "";
    lens[i] = 0;
  }
  for (int i = 0; i < count; i++)
  {
    if (!web_arg(wren, i + 1, api, i < required, &args[i], &lens[i])) return 0;
  }
  return 1;
}

static void web_simple(WrenVM* wren, int op, const char* api, int count, int required, int return_kind)
{
  const char* args[5];
  int lens[5];
  if (!web_collect(wren, api, count, required, args, lens)) return;
  web_invoke(wren, op, args, lens, return_kind);
}

// Clipboard (ops 0..1)
static void clipboard_write(WrenVM* wren) { web_simple(wren, 0, "Clipboard.writeText", 3, 1, 0); }
static void clipboard_read(WrenVM* wren) { web_simple(wren, 1, "Clipboard.readText", 2, 1, 0); }

// Download (ops 2..3)
static void download_save_text(WrenVM* wren) { web_simple(wren, 2, "Download.saveText", 3, 2, 0); }
static void download_save_url(WrenVM* wren) { web_simple(wren, 3, "Download.saveUrl", 2, 1, 0); }

// Device (ops 4..7)
static void device_battery(WrenVM* wren) { web_simple(wren, 4, "Device.battery", 1, 1, 0); }
static void device_network(WrenVM* wren) { web_simple(wren, 5, "Device.network", 0, 0, 1); }
static void device_on_network_change(WrenVM* wren) { web_simple(wren, 6, "Device.onNetworkChange", 1, 1, 0); }
static void device_info(WrenVM* wren) { web_simple(wren, 7, "Device.info", 0, 0, 1); }

// Location (ops 8..14)
static void location_href(WrenVM* wren) { web_simple(wren, 8, "Location.href", 0, 0, 1); }
static void location_pathname(WrenVM* wren) { web_simple(wren, 9, "Location.pathname", 0, 0, 1); }
static void location_search(WrenVM* wren) { web_simple(wren, 10, "Location.search", 0, 0, 1); }
static void location_hash(WrenVM* wren) { web_simple(wren, 11, "Location.hash", 0, 0, 1); }
static void location_assign(WrenVM* wren) { web_simple(wren, 12, "Location.assign", 1, 1, 0); }
static void location_replace(WrenVM* wren) { web_simple(wren, 13, "Location.replace", 1, 1, 0); }
static void location_open(WrenVM* wren) { web_simple(wren, 14, "Location.open", 2, 1, 0); }

// Notify (ops 15..17)
static void notify_permission(WrenVM* wren) { web_simple(wren, 15, "Notify.permission", 0, 0, 1); }
static void notify_request_permission(WrenVM* wren) { web_simple(wren, 16, "Notify.requestPermission", 1, 1, 0); }
static void notify_show(WrenVM* wren) { web_simple(wren, 17, "Notify.show", 5, 1, 0); }

#ifdef MB_ANDROID
// AppLauncher (ops 40..43) — Android package launching / visibility.
// The host decides how to resolve a package name; the bridge only marshals
// strings so no platform detail leaks into the VM.
static void app_open_package(WrenVM* wren) { web_simple(wren, 40, "AppLauncher.openPackage", 1, 1, 0); }
static void app_can_open_package(WrenVM* wren) { web_simple(wren, 41, "AppLauncher.canOpenPackage", 1, 1, 2); }
static void app_open_intent(WrenVM* wren) { web_simple(wren, 42, "AppLauncher.openIntent", 2, 1, 0); }
static void app_package_name(WrenVM* wren) { web_simple(wren, 43, "AppLauncher.packageName", 0, 0, 1); }
#endif

// DOM (ops 20..37)
static void dom_create(WrenVM* wren) { web_simple(wren, 20, "DOM.create", 2, 2, 1); }
static void dom_create_from_xml(WrenVM* wren) { web_simple(wren, 21, "DOM.createFromXml", 1, 1, 1); }
static void dom_append(WrenVM* wren) { web_simple(wren, 22, "DOM.append", 2, 2, 0); }
static void dom_prepend(WrenVM* wren) { web_simple(wren, 23, "DOM.prepend", 2, 2, 0); }
static void dom_insert_before(WrenVM* wren) { web_simple(wren, 24, "DOM.insertBefore", 3, 3, 0); }
static void dom_replace(WrenVM* wren) { web_simple(wren, 25, "DOM.replace", 2, 2, 0); }
static void dom_remove(WrenVM* wren) { web_simple(wren, 26, "DOM.remove", 1, 1, 0); }
static void dom_clear(WrenVM* wren) { web_simple(wren, 27, "DOM.clear", 1, 1, 0); }
static void dom_set_content(WrenVM* wren) { web_simple(wren, 28, "DOM.setContent", 2, 2, 0); }
static void dom_set_attr(WrenVM* wren) { web_simple(wren, 29, "DOM.setAttr", 3, 3, 0); }
static void dom_get_attr(WrenVM* wren) { web_simple(wren, 30, "DOM.getAttr", 2, 2, 1); }
static void dom_remove_attr(WrenVM* wren) { web_simple(wren, 31, "DOM.removeAttr", 2, 2, 0); }
static void dom_set_text(WrenVM* wren) { web_simple(wren, 32, "DOM.setText", 2, 2, 0); }
static void dom_get_text(WrenVM* wren) { web_simple(wren, 33, "DOM.getText", 1, 1, 1); }
static void dom_exists(WrenVM* wren) { web_simple(wren, 34, "DOM.exists", 1, 1, 2); }
static void dom_children(WrenVM* wren) { web_simple(wren, 35, "DOM.children", 1, 1, 1); }
static void dom_parent(WrenVM* wren) { web_simple(wren, 36, "DOM.parent", 1, 1, 1); }
static void dom_on(WrenVM* wren) { web_simple(wren, 37, "DOM.on", 3, 3, 0); }

// HTTP.get_(url, onSuccess, onError) — starts an asynchronous request and returns
// immediately; the host invokes the App callbacks when it completes.
static void http_get_foreign(WrenVM* wren)
{
  const char* url = NULL;
  int url_len = require_string(wren, 1, "HTTP.get", &url);
  if (url_len < 0) return;
  const char* ok = NULL;
  int ok_len = require_string(wren, 2, "HTTP.get", &ok);
  if (ok_len < 0) return;

  const char* err = "";
  int err_len = 0;
  WrenType err_type = wrenGetSlotType(wren, 3);
  if (err_type == WREN_TYPE_STRING)
  {
    err = wrenGetSlotBytes(wren, 3, &err_len);
  }
  else if (err_type != WREN_TYPE_NULL)
  {
    abort_usage(wren, "HTTP.get", "a string or null for the error callback", "another type");
    return;
  }

  out_buf[0] = '\0';
  int r = mb_host_http(url, url_len, ok, ok_len, err, err_len, out_buf, MB_OUT_CAP);
  finish_ui_call(wren, r, 0);
}

static WrenForeignMethodFn bindForeignMethod(WrenVM* wren, const char* module,
                                             const char* class_name, bool is_static,
                                             const char* signature)
{
  (void)wren;
  if (strcmp(module, "main") != 0) return NULL;
  if (!is_static) return NULL;
  if (strcmp(class_name, "UI") == 0)
  {
    if (strcmp(signature, "set(_,_)") == 0) return ui_set;
    if (strcmp(signature, "get(_)") == 0) return ui_get;
    if (strcmp(signature, "show(_)") == 0) return ui_show;
    if (strcmp(signature, "hide(_)") == 0) return ui_hide;
    if (strcmp(signature, "navigate(_)") == 0) return ui_navigate;
    if (strcmp(signature, "alert(_)") == 0) return ui_alert;
    if (strcmp(signature, "log(_)") == 0) return ui_log;
    if (strcmp(signature, "back()") == 0) return ui_back;
    if (strcmp(signature, "canBack()") == 0) return ui_can_back;
    if (strcmp(signature, "toast_(_,_)") == 0) return ui_toast;
    return NULL;
  }
  if (strcmp(class_name, "Storage") == 0)
  {
    if (strcmp(signature, "set(_,_)") == 0) return storage_set;
    if (strcmp(signature, "get(_)") == 0) return storage_get;
    if (strcmp(signature, "remove(_)") == 0) return storage_remove;
    if (strcmp(signature, "clear()") == 0) return storage_clear;
    return NULL;
  }
  if (strcmp(class_name, "HTTP") == 0)
  {
    if (strcmp(signature, "get_(_,_,_)") == 0) return http_get_foreign;
    return NULL;
  }
  if (strcmp(class_name, "I18n") == 0)
  {
    if (strcmp(signature, "locale_()") == 0) return i18n_locale;
    if (strcmp(signature, "setLocale_(_)") == 0) return i18n_set_locale;
    if (strcmp(signature, "t_(_)") == 0) return i18n_t;
    if (strcmp(signature, "has_(_)") == 0) return i18n_has;
    return NULL;
  }
  if (strcmp(class_name, "Clipboard") == 0)
  {
    if (strcmp(signature, "writeText_(_,_,_)") == 0) return clipboard_write;
    if (strcmp(signature, "readText_(_,_)") == 0) return clipboard_read;
    return NULL;
  }
  if (strcmp(class_name, "Download") == 0)
  {
    if (strcmp(signature, "saveText_(_,_,_)") == 0) return download_save_text;
    if (strcmp(signature, "saveUrl_(_,_)") == 0) return download_save_url;
    return NULL;
  }
  if (strcmp(class_name, "Device") == 0)
  {
    if (strcmp(signature, "battery_(_)") == 0) return device_battery;
    if (strcmp(signature, "network_()") == 0) return device_network;
    if (strcmp(signature, "onNetworkChange_(_)") == 0) return device_on_network_change;
    if (strcmp(signature, "info_()") == 0) return device_info;
    return NULL;
  }
#ifdef MB_ANDROID
  if (strcmp(class_name, "AppLauncher") == 0)
  {
    if (strcmp(signature, "openPackage_(_)") == 0) return app_open_package;
    if (strcmp(signature, "canOpenPackage_(_)") == 0) return app_can_open_package;
    if (strcmp(signature, "openIntent_(_,_)") == 0) return app_open_intent;
    if (strcmp(signature, "packageName_()") == 0) return app_package_name;
    return NULL;
  }
#endif
  if (strcmp(class_name, "Location") == 0)
  {
    if (strcmp(signature, "href_()") == 0) return location_href;
    if (strcmp(signature, "pathname_()") == 0) return location_pathname;
    if (strcmp(signature, "search_()") == 0) return location_search;
    if (strcmp(signature, "hash_()") == 0) return location_hash;
    if (strcmp(signature, "assign_(_)") == 0) return location_assign;
    if (strcmp(signature, "replace_(_)") == 0) return location_replace;
    if (strcmp(signature, "open_(_,_)") == 0) return location_open;
    return NULL;
  }
  if (strcmp(class_name, "Notify") == 0)
  {
    if (strcmp(signature, "permission_()") == 0) return notify_permission;
    if (strcmp(signature, "requestPermission_(_)") == 0) return notify_request_permission;
    if (strcmp(signature, "show_(_,_,_,_,_)") == 0) return notify_show;
    return NULL;
  }
  if (strcmp(class_name, "DOM") == 0)
  {
    if (strcmp(signature, "create_(_,_)") == 0) return dom_create;
    if (strcmp(signature, "createFromXml_(_)") == 0) return dom_create_from_xml;
    if (strcmp(signature, "append_(_,_)") == 0) return dom_append;
    if (strcmp(signature, "prepend_(_,_)") == 0) return dom_prepend;
    if (strcmp(signature, "insertBefore_(_,_,_)") == 0) return dom_insert_before;
    if (strcmp(signature, "replace_(_,_)") == 0) return dom_replace;
    if (strcmp(signature, "remove_(_)") == 0) return dom_remove;
    if (strcmp(signature, "clear_(_)") == 0) return dom_clear;
    if (strcmp(signature, "setContent_(_,_)") == 0) return dom_set_content;
    if (strcmp(signature, "setAttr_(_,_,_)") == 0) return dom_set_attr;
    if (strcmp(signature, "getAttr_(_,_)") == 0) return dom_get_attr;
    if (strcmp(signature, "removeAttr_(_,_)") == 0) return dom_remove_attr;
    if (strcmp(signature, "setText_(_,_)") == 0) return dom_set_text;
    if (strcmp(signature, "getText_(_)") == 0) return dom_get_text;
    if (strcmp(signature, "exists_(_)") == 0) return dom_exists;
    if (strcmp(signature, "children_(_)") == 0) return dom_children;
    if (strcmp(signature, "parent_(_)") == 0) return dom_parent;
    if (strcmp(signature, "on_(_,_,_)") == 0) return dom_on;
    return NULL;
  }
  return NULL;
}

// --- Exported API -----------------------------------------------------------------

MB_EXPORT int mb_version(void)
{
  return WREN_VERSION_NUMBER;
}

MB_EXPORT void* mb_alloc(int size)
{
  if (size <= 0) return NULL;
  return malloc((size_t)size);
}

MB_EXPORT void mb_free(void* pointer)
{
  free(pointer);
}

MB_EXPORT int mb_wren_init(void)
{
  if (vm != NULL) return 0;
  WrenConfiguration config;
  wrenInitConfiguration(&config);
  config.reallocateFn = reallocateFn;
  config.writeFn = writeFn;
  config.errorFn = errorFn;
  config.bindForeignMethodFn = bindForeignMethod;
  vm = wrenNewVM(&config);
  if (vm == NULL) return -1;
  return 0;
}

// Returns 0 on success, 1 on compile error, 2 on runtime error, negative on
// bridge failures (allocation or argument problems).
MB_EXPORT int mb_wren_interpret(const char* module, int module_len,
                                const char* source, int source_len)
{
  if (vm == NULL) return -10;
  if (module == NULL || module_len <= 0 || module_len >= 64) return -11;
  if (source_len < 0) return -12;
  char module_buf[64];
  memcpy(module_buf, module, (size_t)module_len);
  module_buf[module_len] = '\0';

  char* text = (char*)malloc((size_t)source_len + 1);
  if (text == NULL) return -13;
  if (source_len > 0) memcpy(text, source, (size_t)source_len);
  text[source_len] = '\0';

  WrenInterpretResult result = wrenInterpret(vm, module_buf, text);
  free(text);
  return (int)result;
}

MB_EXPORT int mb_wren_has_variable(const char* module, int module_len,
                                   const char* name, int name_len)
{
  if (vm == NULL) return -1;
  if (module_len <= 0 || module_len >= 64 || name_len <= 0 || name_len >= 128) return -2;
  char module_buf[64], name_buf[128];
  memcpy(module_buf, module, (size_t)module_len); module_buf[module_len] = '\0';
  memcpy(name_buf, name, (size_t)name_len); name_buf[name_len] = '\0';
  if (!wrenHasModule(vm, module_buf)) return 0;
  return wrenHasVariable(vm, module_buf, name_buf) ? 1 : 0;
}

// Instantiates `module.ClassName.new()` and keeps the instance for event calls.
// Returns 0 on success, WrenInterpretResult values on failure.
MB_EXPORT int mb_wren_instantiate(const char* class_name, int class_len)
{
  if (vm == NULL) return -10;
  if (class_name == NULL || class_len <= 0 || class_len >= 128) return -11;
  char name[128];
  memcpy(name, class_name, (size_t)class_len);
  name[class_len] = '\0';

  if (!wrenHasModule(vm, "main") || !wrenHasVariable(vm, "main", name)) return -20;

  if (app_instance != NULL) { wrenReleaseHandle(vm, app_instance); app_instance = NULL; }
  if (app_ctor != NULL) { wrenReleaseHandle(vm, app_ctor); app_ctor = NULL; }
  app_ctor = wrenMakeCallHandle(vm, "new()");
  if (app_ctor == NULL) return -21;

  wrenEnsureSlots(vm, 1);
  wrenGetVariable(vm, "main", name, 0);
  WrenInterpretResult result = wrenCall(vm, app_ctor);
  if (result != WREN_RESULT_SUCCESS)
  {
    wrenReleaseHandle(vm, app_ctor);
    app_ctor = NULL;
    return (int)result;
  }
  app_instance = wrenGetSlotHandle(vm, 0);
  if (app_instance == NULL) return -22;
  return 0;
}

MB_EXPORT int mb_wren_has_instance(void)
{
  return app_instance != NULL ? 1 : 0;
}

// Checks whether the App instance's class implements `signature` (e.g. "onTime()").
// Unlike mb_wren_has_method this never touches the VM API stack, so it is safe
// to call from a host import while Wren is executing (e.g. inside HTTP.get).
MB_EXPORT int mb_wren_has_app_method(const char* signature, int signature_len)
{
  if (vm == NULL) return -10;
  if (app_instance == NULL) return 0;
  if (signature == NULL || signature_len <= 0 || signature_len >= 160) return -11;
  Value value = app_instance->value;
  if (!IS_OBJ(value)) return 0;
  ObjClass* klass = wrenGetClass(vm, value);
  int symbol = wrenSymbolTableFind(&vm->methodNames, signature, (size_t)signature_len);
  if (symbol < 0 || symbol >= klass->methods.count) return 0;
  return klass->methods.data[symbol].type != METHOD_NONE ? 1 : 0;
}

// Returns 1 when `class_name` (or its metaclass when is_static) has a method
// matching the Wren signature, e.g. "increment()" or "new()".
MB_EXPORT int mb_wren_has_method(const char* class_name, int class_len,
                                 const char* signature, int signature_len,
                                 int is_static)
{
  if (vm == NULL) return -10;
  if (class_len <= 0 || class_len >= 128 || signature_len <= 0 || signature_len >= 160) return -11;
  char name[128];
  memcpy(name, class_name, (size_t)class_len);
  name[class_len] = '\0';
  if (!wrenHasModule(vm, "main") || !wrenHasVariable(vm, "main", name)) return 0;

  wrenEnsureSlots(vm, 1);
  wrenGetVariable(vm, "main", name, 0);
  Value value = vm->apiStack[0];
  if (!IS_CLASS(value)) return 0;

  ObjClass* target = is_static ? wrenGetClass(vm, value) : AS_CLASS(value);
  int symbol = wrenSymbolTableFind(&vm->methodNames, signature, (size_t)signature_len);
  if (symbol < 0 || symbol >= target->methods.count) return 0;
  return target->methods.data[symbol].type != METHOD_NONE ? 1 : 0;
}

// Calls a zero-argument method on the App instance. `method` is the plain name.
// Returns 0 on success, WrenInterpretResult values on failure.
MB_EXPORT int mb_wren_call(const char* method, int method_len)
{
  if (vm == NULL) return -10;
  if (app_instance == NULL) return -11;
  if (method == NULL || method_len <= 0 || method_len >= 150) return -12;

  char signature[160];
  memcpy(signature, method, (size_t)method_len);
  signature[method_len] = '(';
  signature[method_len + 1] = ')';
  signature[method_len + 2] = '\0';

  WrenHandle* handle = NULL;
  bool cached = false;
  for (int i = 0; i < handle_cache_count; i++)
  {
    if (strcmp(handle_cache[i].signature, signature) == 0)
    {
      handle = handle_cache[i].handle;
      cached = true;
      break;
    }
  }
  if (handle == NULL)
  {
    handle = wrenMakeCallHandle(vm, signature);
    if (handle == NULL) return -13;
    if (handle_cache_count < MB_HANDLE_CACHE)
    {
      strcpy(handle_cache[handle_cache_count].signature, signature);
      handle_cache[handle_cache_count].handle = handle;
      handle_cache_count++;
      cached = true;
    }
  }

  wrenEnsureSlots(vm, 1);
  wrenSetSlotHandle(vm, 0, app_instance);
  WrenInterpretResult result = wrenCall(vm, handle);
  if (!cached) wrenReleaseHandle(vm, handle);
  return (int)result;
}

// Calls a one-argument method on the App instance with a string argument.
// Used for asynchronous HTTP completion callbacks.
MB_EXPORT int mb_wren_call_string(const char* method, int method_len,
                                  const char* arg, int arg_len)
{
  if (vm == NULL) return -10;
  if (app_instance == NULL) return -11;
  if (method == NULL || method_len <= 0 || method_len >= 150) return -12;
  if (arg == NULL) { arg = ""; arg_len = 0; }
  if (arg_len < 0) return -12;

  char signature[160];
  memcpy(signature, method, (size_t)method_len);
  signature[method_len] = '(';
  signature[method_len + 1] = '_';
  signature[method_len + 2] = ')';
  signature[method_len + 3] = '\0';

  WrenHandle* handle = NULL;
  bool cached = false;
  for (int i = 0; i < handle_cache_count; i++)
  {
    if (strcmp(handle_cache[i].signature, signature) == 0)
    {
      handle = handle_cache[i].handle;
      cached = true;
      break;
    }
  }
  if (handle == NULL)
  {
    handle = wrenMakeCallHandle(vm, signature);
    if (handle == NULL) return -13;
    if (handle_cache_count < MB_HANDLE_CACHE)
    {
      strcpy(handle_cache[handle_cache_count].signature, signature);
      handle_cache[handle_cache_count].handle = handle;
      handle_cache_count++;
      cached = true;
    }
  }

  wrenEnsureSlots(vm, 2);
  wrenSetSlotHandle(vm, 0, app_instance);
  wrenSetSlotBytes(vm, 1, arg, (size_t)arg_len);
  WrenInterpretResult result = wrenCall(vm, handle);
  if (!cached) wrenReleaseHandle(vm, handle);
  return (int)result;
}

// Loads the optional "random" module is disabled; "meta" is disabled too.
// This export lets the host report which optional modules are compiled in.
MB_EXPORT int mb_opt_random(void) { return 0; }
MB_EXPORT int mb_opt_meta(void) { return 0; }

MB_EXPORT void mb_wren_shutdown(void)
{
  if (vm == NULL) return;
  release_handles();
  wrenFreeVM(vm);
  vm = NULL;
}
