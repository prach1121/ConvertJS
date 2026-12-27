var showCoords = false;

function openMenu() {
  var buttons = {};
  buttons["Coordinates: " + (showCoords ? "ON" : "OFF")] = function () {
    showCoords = !showCoords;
    if (!showCoords) mc.hud("coords", "");
    openMenu();
  };
  buttons["Say GG"] = function () { mc.send("gg"); };
  mc.menu("My Utility Mod", buttons);
}

mc.command("menu", openMenu);

mc.on("tick", function () {
  if (showCoords) {
    mc.hud("coords", "XYZ " + Math.floor(mc.x()) + " " + Math.floor(mc.y()) + " " + Math.floor(mc.z()));
  }
});
