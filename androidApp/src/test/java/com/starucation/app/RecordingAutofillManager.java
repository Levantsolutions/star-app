package com.starucation.app;

import android.graphics.Rect;
import android.view.View;
import android.view.autofill.AutofillManager;
import android.view.autofill.AutofillValue;
import java.util.ArrayList;
import java.util.List;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowAutofillManager;

/**
 * D-248 review S4: records what Compose tells the platform's autofill manager about virtual (Compose) fields, as it
 * calls it, before the platform filters anything: each field entered, and each value changed. Robolectric's own
 * autofill shadow is kept (this extends it). Used only where a test names it in its Config.
 */
@Implements(AutofillManager.class)
public class RecordingAutofillManager extends ShadowAutofillManager {
    /** The virtual ids entered, in order. */
    public static final List<Integer> entered = new ArrayList<>();
    /** The virtual ids whose value was sent, in order, with the value's text. */
    public static final List<String> changed = new ArrayList<>();

    public static void clear() {
        entered.clear();
        changed.clear();
    }

    @Implementation
    protected void notifyViewEntered(View view, int virtualId, Rect absBounds) {
        entered.add(virtualId);
    }

    @Implementation
    protected void notifyValueChanged(View view, int virtualId, AutofillValue value) {
        changed.add(virtualId + ":" + (value != null && value.isText() ? value.getTextValue() : value));
    }
}
