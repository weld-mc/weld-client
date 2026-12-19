package com.sjims.weldclient;

/** What Weld Client's mixins call (they live in another package). */
public final class WeldClientHooks {
	private WeldClientHooks() {}

	/**
	 * A failure in the join's component update: if it's a server's component, handles it (see
	 * {@link Handshake#patchFailed}) and returns true, so the update runs again without the changes.
	 */
	public static boolean componentsFailed(RuntimeException e) {
		ComponentCopy.PatchFailure failure = ComponentCopy.PatchFailure.in(e);
		if (failure == null) {
			return false;
		}
		Handshake.patchFailed(failure);
		return true;
	}
}
