class App {
  construct new() {
    _count = 0
    _replies = 0
    var saved = Storage.get("note")
    UI.set("counter", "0")
    UI.set("status", I18n.t("counter.ready"))
    UI.set("note", saved)
    UI.set("draft", "")
    UI.set("storageText", saved == "" ? I18n.t("notes.storedNothing") : I18n.t("notes.stored") + saved)
    UI.set("sheetOpen", false)
    UI.set("section", "home")
    UI.set("orderText", I18n.t("queue.orderPrefix") + "design,budget,launch,inbox")
    UI.set("reply", I18n.t("chat.initialReply"))
    UI.set("language", I18n.locale)
    UI.set("langMessage", I18n.t("lang.message"))
  }

  bump() {
    UI.set("status", "Button pressed")
  }

  increment() {
    _count = _count + 1
    UI.set("counter", "%(_count)")
    UI.set("status", "Incremented")
  }

  decrement() {
    _count = _count - 1
    UI.set("counter", "%(_count)")
    UI.set("status", "Decremented")
  }

  queueChanged() {
    UI.set("orderText", I18n.t("queue.orderPrefix") + UI.get("queueOrder"))
    UI.set("status", "Reordered")
  }

  sectionChanged() {
    UI.set("status", "Nav: " + UI.get("section"))
  }

  sendReply() {
    _replies = _replies + 1
    UI.set("reply", I18n.t("chat.replyPrefix") + "%(_replies)")
  }

  languageChanged() {
    I18n.setLocale(UI.get("language"))
    UI.set("langMessage", I18n.t("lang.message"))
  }

  saveNote() {
    var note = UI.get("note")
    Storage.set("note", note)
    UI.set("storageText", note == "" ? I18n.t("notes.storedNothing") : I18n.t("notes.stored") + note)
    UI.toast("Note saved")
  }

  restoreNote() {
    var note = Storage.get("note")
    UI.set("note", note)
    UI.set("storageText", note == "" ? I18n.t("notes.storedNothing") : I18n.t("notes.stored") + note)
    UI.set("status", "Restored from storage")
  }

  clearNotes() {
    Storage.clear()
    UI.set("note", "")
    UI.set("draft", "")
    UI.set("storageText", I18n.t("notes.storedNothing"))
    UI.toast("Saved notes cleared")
  }

  openSmooth() {
    UI.navigate("details")
  }

  openFullscreen() {
    UI.navigate("details")
  }

  openInstant() {
    UI.navigate("details")
  }

  alertHere() {
    UI.alert("Everything is saved.")
  }

  showToast() {
    UI.toast("Search is offline in this demo")
  }

  toastAction() {
    UI.toast("Message archived", "undo")
  }

  undo() {
    UI.set("status", "Archive undone")
  }

  openSheet() {
    UI.show("sheet")
  }

  closeSheet() {
    UI.hide("sheet")
  }

  sheetChanged() {
    UI.set("status", "Sheet open: " + UI.get("sheetOpen"))
  }

  sheetSend() {
    UI.hide("sheet")
    UI.set("status", "Queue sent")
  }

  sheetFlag() {
    UI.set("status", "Everything flagged")
  }

  detailTapped() {
    UI.set("detailStatus", "Tapped on the details screen")
  }

  goBack() {
    UI.back()
  }
}
