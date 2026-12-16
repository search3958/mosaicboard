class App {
  construct new() {
    _count = 0
    _replies = 0
    var saved = Storage.get("note")
    UI.set("counter", "0")
    UI.set("status", "Ready")
    UI.set("note", saved)
    UI.set("draft", "")
    UI.set("storageText", saved == "" ? "Stored: (nothing)" : "Stored: " + saved)
    UI.set("sheetOpen", false)
    UI.set("section", "home")
    UI.set("orderText", "Order: design,budget,launch,inbox")
    UI.set("reply", "Anything else?")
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
    UI.set("orderText", "Order: " + UI.get("queueOrder"))
    UI.set("status", "Reordered")
  }

  sectionChanged() {
    UI.set("status", "Nav: " + UI.get("section"))
  }

  sendReply() {
    _replies = _replies + 1
    UI.set("reply", "Reply %(_replies)")
  }

  saveNote() {
    var note = UI.get("note")
    Storage.set("note", note)
    UI.set("storageText", note == "" ? "Stored: (nothing)" : "Stored: " + note)
    UI.toast("Note saved")
  }

  restoreNote() {
    var note = Storage.get("note")
    UI.set("note", note)
    UI.set("storageText", note == "" ? "Stored: (nothing)" : "Stored: " + note)
    UI.set("status", "Restored from storage")
  }

  clearNotes() {
    Storage.clear()
    UI.set("note", "")
    UI.set("draft", "")
    UI.set("storageText", "Stored: (nothing)")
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
