var Minecraft = Packages.net.minecraft.client.Minecraft;

mc.command("jump", function () {
  Minecraft.getInstance().player.jumpFromGround();
});
