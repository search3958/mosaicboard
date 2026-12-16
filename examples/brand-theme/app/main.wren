class App {
  construct new() {
    UI.set("brandStatus", "Ready")
    UI.set("brandTab", "one")
  }

  brandAction() {
    UI.set("brandStatus", "Primary action pressed")
  }

  brandChip() {
    UI.set("brandStatus", "Secondary action pressed")
  }

  brandTabChanged() {
    UI.set("brandStatus", "Tab: " + UI.get("brandTab"))
  }

  brandItem() {
    UI.set("brandStatus", "List row pressed")
  }

  brandCheckChanged() {
    UI.set("brandStatus", "Checkbox: " + UI.get("brandCheck"))
  }

  brandSwitchChanged() {
    UI.set("brandStatus", "Switch: " + UI.get("brandSwitch"))
  }

  brandSelectChanged() {
    UI.set("brandStatus", "Selected: " + UI.get("brandSelect"))
  }

  brandFab() {
    UI.set("brandStatus", "FAB pressed")
  }
}
