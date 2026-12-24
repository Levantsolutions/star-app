package com.starucation.app;

import android.view.accessibility.AccessibilityManager;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowAccessibilityManager;

/**
 * D-248: an accessibility request answers as one from an accessibility tool, as TalkBack's are, so the TalkBack tests
 * read private fields (marked sensitive) as TalkBack does. A test of what another service is given sets
 * [fromTool] false for its own run. Robolectric's own accessibility shadow is kept (this extends it).
 */
@Implements(AccessibilityManager.class)
public class ToolAccessibilityManager extends ShadowAccessibilityManager {
    /** Whether the current request is from an accessibility tool; StarTestRunner puts it back to true for each test. */
    public static boolean fromTool = true;

    @Implementation(minSdk = 34)
    protected boolean isRequestFromAccessibilityTool() {
        return fromTool;
    }
}
