package com.starucation.app.ui.components

import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Payments
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.School
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Policy
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.RequestQuote
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.ui.graphics.vector.ImageVector
import com.starucation.core.capability.Module

/**
 * The app's one icon set: Material Symbols' rounded style, from the material-icons-extended library already in the
 * app (Apache License 2.0). The icons are vector code compiled into the app; nothing is downloaded at run time.
 * Icons that point a direction are the auto-mirrored versions, so they turn round in Arabic.
 */
object StarIcons {
    val back: ImageVector get() = Icons.AutoMirrored.Rounded.ArrowBack
    val forward: ImageVector get() = Icons.AutoMirrored.Rounded.KeyboardArrowRight
    val previous: ImageVector get() = Icons.AutoMirrored.Rounded.KeyboardArrowLeft
    val check: ImageVector get() = Icons.Rounded.Check
    val done: ImageVector get() = Icons.Rounded.CheckCircle
    val info: ImageVector get() = Icons.Rounded.Info
    val warning: ImageVector get() = Icons.Rounded.WarningAmber
    val error: ImageVector get() = Icons.Rounded.ErrorOutline
    val notifications: ImageVector get() = Icons.Rounded.Notifications
    val theme: ImageVector get() = Icons.Rounded.Palette
    val profile: ImageVector get() = Icons.Rounded.AccountCircle
    val more: ImageVector get() = Icons.Rounded.MoreHoriz

    /** One icon per area, none shared, so two entries on one screen never look alike (owner, Step B). */
    fun module(m: Module): ImageVector = when (m) {
        Module.TODAY -> Icons.Rounded.Home
        Module.CALENDAR -> Icons.Rounded.CalendarMonth
        Module.EVENTS -> Icons.Rounded.Event
        Module.MESSAGES -> Icons.AutoMirrored.Rounded.Message
        Module.CHAT -> Icons.Rounded.Forum
        Module.ANNOUNCEMENTS -> Icons.Rounded.Campaign
        Module.NOTIFICATIONS -> Icons.Rounded.Notifications
        Module.FEES -> Icons.Rounded.Payments
        Module.TIMETABLE -> Icons.Rounded.Schedule
        Module.HOMEWORK -> Icons.AutoMirrored.Rounded.MenuBook
        Module.CLASSES -> Icons.Rounded.Groups
        Module.ATTENDANCE -> Icons.Rounded.Checklist
        Module.APPROVALS -> Icons.Rounded.TaskAlt
        Module.EXPENSE_APPROVALS -> Icons.Rounded.RequestQuote
        Module.GRADES -> Icons.Rounded.School
        Module.DOCUMENTS -> Icons.Rounded.Folder
        Module.POLICIES -> Icons.Rounded.Policy
        Module.SIGNATURES -> Icons.Rounded.Draw
        Module.SEND_FOR_SIGNATURE -> Icons.AutoMirrored.Rounded.Send
        Module.FORMS -> Icons.Rounded.Description
        Module.EXPENSES -> Icons.AutoMirrored.Rounded.ReceiptLong
        Module.LEAVE -> Icons.Rounded.EventBusy
        Module.HR -> Icons.Rounded.Badge
        Module.REPORTS -> Icons.Rounded.BarChart
        Module.SAFEGUARDING_RAISE -> Icons.Rounded.HealthAndSafety
        Module.SAFEGUARDING_HANDLE -> Icons.Rounded.Shield
    }
}
