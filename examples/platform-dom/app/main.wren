class App {
  construct new() {
    _textCount = 0
    UI.set("downloadName", "mosaicboard-note.txt")
    UI.set("locationTarget", "https://example.com/mosaicboard")
    refreshLocation()
    readPermission()
  }

  // --- Clipboard -----------------------------------------------------------------

  copyText() {
    var text = UI.get("clipText")
    Clipboard.writeText(text, "onCopied", "onClipboardError")
  }

  onCopied() {
    UI.set("clipStatus", "Copied to clipboard")
  }

  onClipboardError(message) {
    UI.set("clipStatus", "Copy failed: " + message)
  }

  pasteText() {
    Clipboard.readText("onPasted", "onPasteError")
  }

  onPasted(text) {
    UI.set("clipText", text)
    UI.set("clipStatus", "Pasted from clipboard")
  }

  onPasteError(message) {
    UI.set("clipStatus", "Paste failed: " + message)
  }

  // --- Download ------------------------------------------------------------------

  saveTextFile() {
    var name = UI.get("downloadName")
    if (name == "") {
      name = "mosaicboard-note.txt"
    }
    var content = UI.get("downloadContent")
    Download.saveText(name, content, "text/plain;charset=utf-8")
    UI.set("downloadStatus", "Saved text as " + name)
  }

  saveSampleUrl() {
    Download.saveUrl("app/assets/sample.txt", "downloaded-sample.txt")
    UI.set("downloadStatus", "Downloading sample.txt")
  }

  // --- Device --------------------------------------------------------------------

  checkBattery() {
    Device.battery("onBattery")
  }

  onBattery(json) {
    UI.set("batteryText", "Battery: " + json)
  }

  refreshNetwork() {
    UI.set("networkText", "Network: " + Device.network())
  }

  showInfo() {
    UI.set("infoText", "Info: " + Device.info())
  }

  listenNetwork() {
    Device.onNetworkChange("onNetworkChanged")
    UI.set("networkEventText", "Network changes: listening")
  }

  onNetworkChanged(json) {
    UI.set("networkEventText", "Network event: " + json)
  }

  // --- Location ------------------------------------------------------------------

  refreshLocation() {
    UI.set("locHref", "href: " + Location.href())
    UI.set("locPath", "pathname: " + Location.pathname())
    UI.set("locSearch", "search: " + Location.search())
    UI.set("locHash", "hash: " + Location.hash())
  }

  locationInput() {
    var url = UI.get("locationTarget")
    if (url == "") {
      url = "https://example.com/mosaicboard"
    }
    return url
  }

  assignLocation() {
    var url = locationInput()
    Location.assign(url)
    UI.set("locationStatus", "assign: " + url)
  }

  replaceLocation() {
    var url = locationInput()
    Location.replace(url)
    UI.set("locationStatus", "replace: " + url)
  }

  openLocationTab() {
    var url = locationInput()
    Location.open(url, true)
    UI.set("locationStatus", "open new tab: " + url)
  }

  openLocationSame() {
    var url = locationInput()
    Location.open(url, false)
    UI.set("locationStatus", "open same tab: " + url)
  }

  // --- Web Notifications -----------------------------------------------------------

  readPermission() {
    UI.set("permissionText", "Permission: " + Notify.permission())
  }

  requestNotifyPermission() {
    Notify.requestPermission("onPermissionResult")
  }

  onPermissionResult(value) {
    UI.set("permissionText", "Permission: " + value)
    UI.set("notifyStatus", "Permission result: " + value)
  }

  showNotification() {
    Notify.show("mosaicboard", "Hello from the platform example", null, "onNotifyShown", "onNotifyError")
  }

  onNotifyShown() {
    UI.set("notifyStatus", "Notification shown")
  }

  onNotifyError(message) {
    UI.set("notifyStatus", "Notification failed: " + message)
  }

  // --- Dynamic DOM ---------------------------------------------------------------

  createThenAppend() {
    if (DOM.exists("createdText")) {
      UI.set("treeInfo", "createdText already exists")
      return
    }
    var id = DOM.create("text", "createdText")
    DOM.setText(id, "Created by DOM.create")
    DOM.append("dynamicArea", id)
    UI.set("treeInfo", "Created and appended: " + id)
  }

  prependItem() {
    if (DOM.exists("prepended")) {
      UI.set("treeInfo", "prepended already exists")
      return
    }
    DOM.prepend("dynamicArea", "<text id='prepended'>Prepended (prepend)</text>")
    UI.set("treeInfo", "Prepended: " + DOM.children("dynamicArea"))
  }

  insertBeforeInitial() {
    if (!DOM.exists("initialItem")) {
      UI.set("treeInfo", "initialItem is gone")
      return
    }
    if (DOM.exists("beforeBtn")) {
      UI.set("treeInfo", "beforeBtn already exists")
      return
    }
    DOM.insertBefore("dynamicArea", "initialItem", "<button id='beforeBtn' on-click='beforeClicked' variant='tonal'>Before initial</button>")
    UI.set("treeInfo", "Inserted before initialItem")
  }

  beforeClicked() {
    UI.set("treeInfo", "beforeBtn clicked")
  }

  replacePrepended() {
    if (!DOM.exists("prepended")) {
      UI.set("treeInfo", "prepended not found")
      return
    }
    DOM.replace("prepended", "<badge id='replacedBadge'>Replaced badge</badge>")
    UI.set("treeInfo", "Replaced prepended with replacedBadge")
  }

  removeCreated() {
    if (!DOM.exists("createdText")) {
      UI.set("treeInfo", "createdText not found")
      return
    }
    DOM.remove("createdText")
    UI.set("treeInfo", "Removed createdText")
  }

  clearDynamic() {
    DOM.clear("dynamicArea")
    UI.set("treeInfo", "Cleared dynamicArea")
  }

  setDynamicContent() {
    DOM.setContent("dynamicArea", "<text id='c1'>First (setContent)</text><text id='c2'>Second (setContent)</text>")
    UI.set("treeInfo", "setContent children: " + DOM.children("dynamicArea"))
  }

  inspectTree() {
    var info = "exists(initialItem)=" + DOM.exists("initialItem").toString
    info = info + " children=" + DOM.children("dynamicArea")
    if (DOM.exists("initialItem")) {
      info = info + " parent=" + DOM.parent("initialItem")
    }
    UI.set("treeInfo", info)
  }

  changeStyle() {
    DOM.setAttr("styleBtn", "variant", "elevated")
    DOM.setAttr("styleBtn", "disabled", "true")
    var info = "variant=" + DOM.getAttr("styleBtn", "variant")
    info = info + " disabled=" + DOM.getAttr("styleBtn", "disabled")
    UI.set("attrInfo", info)
  }

  removeDisabled() {
    DOM.removeAttr("styleBtn", "disabled")
    var info = "variant=" + DOM.getAttr("styleBtn", "variant")
    info = info + " disabled=" + DOM.getAttr("styleBtn", "disabled")
    UI.set("attrInfo", info)
  }

  dynOnClick() {
    UI.set("attrInfo", "styleBtn clicked while enabled")
  }

  changeText() {
    _textCount = _textCount + 1
    var value = "Updated text #" + _textCount.toString
    DOM.setText("editableText", value)
    UI.set("textInfo", "getText=" + DOM.getText("editableText"))
  }

  appendDynamicEventWidgets() {
    if (DOM.exists("dynOnBtn")) {
      UI.set("dynEventStatus", "Dynamic widgets already exist")
      return
    }
    DOM.append("dynamicArea", "<button id='dynOnBtn' variant='tonal'>DOM.on button</button>")
    DOM.append("dynamicArea", "<input id='dynOnInput' placeholder='Type for input event'/>")
    DOM.on("dynOnBtn", "click", "dynOnClicked")
    DOM.on("dynOnInput", "input", "dynOnInputChanged")
    UI.set("dynEventStatus", "Bound click and input")
  }

  dynOnClicked() {
    UI.set("dynEventStatus", "dynOnBtn clicked")
  }

  dynOnInputChanged() {
    UI.set("dynEventStatus", "input: " + UI.get("dynOnInput"))
  }
}
