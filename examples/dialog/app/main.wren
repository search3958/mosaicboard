class App {
  construct new() {
    UI.set("message", "Hello from mosaicboard")
    UI.set("status", "Ready")
  }

  showAlert() {
    var text = UI.get("message")
    if (text == "") text = "Hello from mosaicboard"
    UI.alert(text)
    UI.set("status", "Alert shown")
  }

  showQueued() {
    UI.alert("First alert")
    UI.alert("Second alert")
    UI.set("status", "Two alerts queued")
  }
}
