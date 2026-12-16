class App {
  construct new() {
    UI.set("status", "Ready")
    UI.set("result", "-")
    // The linear loading loop only shows while a request is in flight.
    UI.hide("loading")
  }

  fetchLocal() {
    UI.set("status", "Loading local test API...")
    UI.show("loading")
    HTTP.get("../../api/time?timeZone=Asia/Tokyo", "onLocalTime", "onError")
  }

  fetchPublic() {
    UI.set("status", "Loading public time API...")
    UI.show("loading")
    HTTP.get("https://clockoftheworld.com/api/time/Asia/Tokyo", "onTime", "onError")
  }

  onLocalTime(body) {
    showTime(body, "Local test API")
  }

  onTime(body) {
    showTime(body, "clockoftheworld.com")
  }

  showTime(body, source) {
    UI.hide("loading")
    var dateTime = extract(body, "dateTime")
    if (dateTime == "") dateTime = extract(body, "datetime")
    var zone = extract(body, "timeZone")
    if (zone == "") zone = extract(body, "timezone")
    if (dateTime == "") {
      UI.set("status", "Error: unexpected response from " + source)
      UI.set("result", body)
      return
    }
    UI.set("result", dateTime + " (" + zone + ")")
    UI.set("status", "OK from " + source)
  }

  onError(message) {
    UI.hide("loading")
    UI.set("status", "Error: " + message)
    UI.set("result", "-")
  }

  extract(json, key) {
    var needle = "\"" + key + "\":"
    var pos = json.indexOf(needle)
    if (pos == -1) return ""
    var i = pos + needle.count
    while (i < json.count && (json[i] == " " || json[i] == "\t" || json[i] == "\n" || json[i] == "\r")) {
      i = i + 1
    }
    if (i >= json.count || json[i] != "\"") return ""
    i = i + 1
    var end = json.indexOf("\"", i)
    if (end == -1) return ""
    return json[i...end]
  }
}
