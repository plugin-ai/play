package earth.plugin.android;

/** Dictation keeps captured speech on the phone. */
enum DictationSource {
    SYSTEM, BUNDLED, UNAVAILABLE;

    static DictationSource available(boolean systemOnDevice, boolean bundledLanguage) {
        if (systemOnDevice) return SYSTEM;
        if (bundledLanguage) return BUNDLED;
        return UNAVAILABLE;
    }
}
