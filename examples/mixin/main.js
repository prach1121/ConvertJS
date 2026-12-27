mc.mixin("sendChat", function (text) {
  if (text === "oops") {
    mc.print("Blocked!");
    return false;
  }
});
