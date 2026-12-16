class App {
  construct new() {
    _clicks = 0
    _extraVisible = true
    UI.set("status", "Ready")
    UI.set("greeting", "Hello")
    UI.set("badge", "new")
    UI.set("nameEcho", "Name: (empty)")
    UI.set("bioEcho", "Bio: (empty)")
    UI.set("selectionSummary", "Selection: agree=false, notify=false")
    UI.set("fruitEcho", "Fruit: apple")
    UI.set("volumeText", "Volume: 30")
  }

  sayHello() {
    var name = UI.get("name")
    if (name == "") {
      UI.set("greeting", "Type a name first.")
    } else {
      UI.set("greeting", "Hello, " + name + "!")
    }
    UI.set("status", "Said hello")
  }

  toggleExtra() {
    _extraVisible = !_extraVisible
    if (_extraVisible) {
      UI.show("extra")
      UI.set("status", "Extra shown")
    } else {
      UI.hide("extra")
      UI.set("status", "Extra hidden")
    }
  }

  chipClicked() {
    _clicks = _clicks + 1
    UI.set("badge", _clicks.toString)
    UI.set("status", "Chip clicked " + _clicks.toString + " time(s)")
  }

  nameCommitted() {
    UI.set("nameEcho", "Name: " + UI.get("name"))
  }

  bioCommitted() {
    UI.set("bioEcho", "Bio: " + UI.get("bio"))
  }

  agreeChanged() {
    UI.set("status", "Agree changed to " + UI.get("agree"))
    refreshSelection()
  }

  notifyChanged() {
    UI.set("status", "Notify changed to " + UI.get("notify"))
    refreshSelection()
  }

  refreshSelection() {
    UI.set("selectionSummary", "Selection: agree=" + UI.get("agree") + ", notify=" + UI.get("notify"))
  }

  sizeChanged() {
    UI.set("status", "Size: " + UI.get("size"))
  }

  fruitChanged() {
    UI.set("fruitEcho", "Fruit: " + UI.get("fruit"))
    UI.set("status", "Fruit: " + UI.get("fruit"))
  }

  volumeChanged() {
    UI.set("volumeText", "Volume: " + UI.get("volume"))
    UI.set("status", "Volume: " + UI.get("volume"))
  }

  advanceProgress() {
    var current = Num.fromString(UI.get("progress"))
    var next = current + 25
    if (next > 100) next = 0
    UI.set("progress", next)
    UI.set("status", "Progress: " + next.toString)
  }

  gridOne() { UI.set("status", "Grid cell 1 clicked") }
  gridTwo() { UI.set("status", "Grid cell 2 clicked") }
  gridThree() { UI.set("status", "Grid cell 3 clicked") }
  gridFour() { UI.set("status", "Grid cell 4 clicked") }
  gridFive() { UI.set("status", "Grid cell 5 clicked") }
  gridSix() { UI.set("status", "Grid cell 6 clicked") }
}
