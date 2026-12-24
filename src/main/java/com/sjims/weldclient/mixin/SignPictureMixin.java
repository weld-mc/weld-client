package com.sjims.weldclient.mixin;

import com.sjims.weldclient.Signs;
import net.minecraft.client.gui.screens.inventory.HangingSignEditScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import net.minecraft.resources.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** The editing screen of a mod's sign shows the mod's picture (Signs). */
@Mixin({SignEditScreen.class, HangingSignEditScreen.class})
public abstract class SignPictureMixin {
	@Redirect(method = "<init>", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/resources/Identifier;withDefaultNamespace(Ljava/lang/String;)Lnet/minecraft/resources/Identifier;"))
	private Identifier weld$picture(String path) {
		return Signs.picture(path);
	}
}
