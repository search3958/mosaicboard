class App {
  construct new() {
    _count = 0
    _username = ""
  }

  increment() {
    _count = _count + 1
    UI.set("count", _count.toString)
  }

  decrement() {
    _count = _count - 1
    UI.set("count", _count.toString)
  }

  greet() {
    var name = UI.get("username")
    if (name == "") {
      UI.set("greeting", "Please enter a name.")
      return
    }
    UI.set("greeting", "Hello, " + name + "!")
    UI.log("greeted " + name)
  }
}
