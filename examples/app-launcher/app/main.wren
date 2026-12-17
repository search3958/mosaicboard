class App {
  construct new() {
    UI.set("packageName", "This app is " + AppLauncher.packageName())
    refresh()
  }

  // --- package presence ------------------------------------------------------------

  installed(package) {
    if (AppLauncher.canOpenPackage(package)) {
      return "yes"
    }
    return "no"
  }

  refresh() {
    UI.set("status", "Settings: " + installed("com.android.settings") +
      "   Chrome: " + installed("com.android.chrome") +
      "   Maps: " + installed("com.google.android.apps.maps"))
  }

  // --- launch by package -----------------------------------------------------------

  openSettings() {
    launch("com.android.settings", "Settings")
  }

  openChrome() {
    launch("com.android.chrome", "Chrome")
  }

  launch(package, name) {
    if (!AppLauncher.canOpenPackage(package)) {
      UI.toast(name + " is not installed (or not visible to this app)")
      return
    }
    AppLauncher.openPackage(package)
    UI.toast("Opening " + name)
  }

  // --- deep links -------------------------------------------------------------------

  openMaps() {
    if (!AppLauncher.canOpenPackage("com.google.android.apps.maps")) {
      UI.toast("Maps is not installed")
      return
    }
    AppLauncher.openIntent("geo:35.6812,139.7671?q=Tokyo+Station", "com.google.android.apps.maps")
  }

  openMail() {
    AppLauncher.openIntent("mailto:hello@example.com?subject=mosaicboard")
    UI.toast("Pick a mail app")
  }

  openAppDetails() {
    AppLauncher.openIntent("intent:#Intent;action=android.settings.APPLICATION_DETAILS_SETTINGS;end")
  }

  // --- URLs and actions ---------------------------------------------------------------

  openWebsite() {
    Location.open("https://search3958.github.io")
  }

  openWifiSettings() {
    AppLauncher.openIntent("android.settings.WIFI_SETTINGS")
  }

  tellMissing() {
    UI.toast("A missing app is either not installed or hidden by Android 11+ <queries>")
  }
}
