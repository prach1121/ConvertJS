mc.command("greet", function (name) {
  mc.print(mc.use("library.greet", name || "friend"));
});
