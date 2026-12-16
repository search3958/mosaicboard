class App {
  construct new() {
    UI.set("status", "Ready")
    UI.set("widgetCount", "0")
    UI.set("historyText", "Can go back: false")
  }

  openDetails() {
    UI.navigate("details")
  }

  openSettings() {
    UI.navigate("settings")
  }

  goHome() {
    UI.navigate("main")
  }

  goBack() {
    UI.back()
  }

  refreshHistory() {
    UI.set("historyText", "Can go back: " + UI.canBack().toString)
    UI.set("status", "History checked")
  }

  incrementWidget() {
    var current = Num.fromString(UI.get("widgetCount"))
    UI.set("widgetCount", (current + 1).toString)
  }
}
