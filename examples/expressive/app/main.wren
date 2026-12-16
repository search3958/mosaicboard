class App {
  construct new() {
    _extraVisible = true
    UI.set("view", "overview")
    UI.set("status", "Ready")
    UI.set("greeting", "Waiting for a greeting")
    UI.set("sortEcho", "Sort: recent")
    UI.set("inboxBadge", "3")
  }

  viewChanged() {
    UI.set("status", "View: " + UI.get("view"))
  }

  saveTapped() {
    UI.set("status", "Saved to your library")
  }

  starredTapped() {
    UI.set("status", "Starred")
  }

  motionToggled() {
    UI.set("status", "Motion section open: " + UI.get("motionOpen"))
  }

  openDetails() {
    UI.navigate("details")
  }

  toggleExtra() {
    if (_extraVisible) {
      UI.hide("extraPanel")
      _extraVisible = false
      UI.set("status", "Panel hidden")
    } else {
      UI.show("extraPanel")
      _extraVisible = true
      UI.set("status", "Panel shown")
    }
  }

  sayHello() {
    UI.set("greeting", "Hello there")
  }

  sayBye() {
    UI.set("greeting", "See you soon")
  }

  agreeChanged() {
    UI.set("status", "Remember: " + UI.get("agree"))
  }

  notifyChanged() {
    UI.set("status", "Notifications: " + UI.get("notify"))
  }

  sizeChanged() {
    UI.set("status", "Size: " + UI.get("size"))
  }

  sortChanged() {
    UI.set("sortEcho", "Sort: " + UI.get("sort"))
    UI.set("status", "Sort: " + UI.get("sort"))
  }

  resetAll() {
    UI.set("agree", false)
    UI.set("notify", false)
    UI.set("size", "M")
    UI.set("sort", "recent")
    UI.set("sortEcho", "Sort: recent")
    UI.set("greeting", "Waiting for a greeting")
    UI.set("status", "Reset")
  }

  menuChanged() {
    UI.set("status", "Menu open: " + UI.get("menuOpen"))
  }

  fabHello() {
    UI.set("status", "Hello from the FAB")
  }

  goBack() {
    UI.back()
  }

  detailTapped() {
    UI.set("detailStatus", "Tapped on the details screen")
  }

  detailCheckChanged() {
    UI.set("detailStatus", "Checkbox: " + UI.get("detailCheck"))
  }
}
