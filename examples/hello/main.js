mc.command("hello", function (args) {
  mc.print("Hello " + (args || "world") + "!");
});

mc.command("pos", function () {
  mc.print("X " + Math.floor(mc.x()) + " Y " + Math.floor(mc.y()) + " Z " + Math.floor(mc.z()));
});

mc.on("join", function () {
  mc.print("Hello mod is running");
});

var warned = false;
mc.on("tick", function () {
  var low = mc.health() < 6;
  if (low && !warned) mc.print("Low health!");
  warned = low;
});
