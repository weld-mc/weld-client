package com.sjims.weldclient;

import net.minecraft.server.packs.repository.RepositorySource;

/** For the mixins, which live in another package: the content pack's source. */
public final class WeldClientPacks {
	private WeldClientPacks() {}

	public static RepositorySource source() {
		return ContentPack.source();
	}
}
