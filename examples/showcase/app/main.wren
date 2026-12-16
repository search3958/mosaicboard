class App {
  construct new() {
    _visible = true
    _visits = 0
  }

  toggleDetails() {
    _visible = !_visible
    if (_visible) {
      UI.show("details")
      UI.set("message", "Details shown")
      UI.log("show details")
    } else {
      UI.hide("details")
      UI.set("message", "Details hidden")
      UI.log("hide details")
    }
  }

  notify() {
    UI.alert("Note: " + UI.get("note"))
  }

  openSettings() {
    UI.navigate("settings")
  }

  bumpVisits() {
    _visits = _visits + 1
    UI.set("visits", _visits.toString)
  }

  readNote() {
    UI.set("message", "Note is: " + UI.get("note"))
  }

  back() {
    UI.navigate("main")
  }
}
