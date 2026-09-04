package com.snowops.config;

/**
 * Canonical release identity used by runtime safety checks and API metadata.
 * File/package manifests are synchronized from the root VERSION file during a release pass.
 */
public final class ReleaseIdentity {
    public static final String RELEASE = "42";
    public static final String SEMANTIC_VERSION = "0.42.0";

    private ReleaseIdentity() {
    }
}
