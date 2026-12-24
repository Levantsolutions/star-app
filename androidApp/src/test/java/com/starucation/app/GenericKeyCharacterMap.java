package com.starucation.app;

import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowKeyCharacterMap;

/**
 * D-242: the phone's character map for letters under Ctrl, Alt or Meta, for tests that press key chords. Android's
 * Generic.kcm gives a letter no character with those keys down ({@code ctrl, alt, meta: none}), so Ctrl+C reaches a
 * text field as the copy chord; Robolectric's own map ignores the modifier and gives {@code c}, which Compose then
 * types. Every other key is Robolectric's map as it is. (Java, as a shadow's static method hides its parent's.)
 */
@Implements(KeyCharacterMap.class)
public class GenericKeyCharacterMap extends ShadowKeyCharacterMap {
    private static final int CHORD = KeyEvent.META_CTRL_ON | KeyEvent.META_ALT_ON | KeyEvent.META_META_ON;

    @Implementation
    protected static char nativeGetCharacter(long ptr, int keyCode, int metaState) {
        if ((metaState & CHORD) != 0 && keyCode >= KeyEvent.KEYCODE_A && keyCode <= KeyEvent.KEYCODE_Z) {
            return 0;
        }
        return ShadowKeyCharacterMap.nativeGetCharacter(ptr, keyCode, metaState);
    }
}
