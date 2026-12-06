package com.starucation.app.ui.components

import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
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
    val check: ImageVector get() = Icons.Rounded.Check
    val done: ImageVector get() = Icons.Rounded.CheckCircle
    val info: ImageVector get() = Icons.Rounded.Info
    val warning: ImageVector get() = Icons.Rounded.WarningAmber
    val error: ImageVector get() = Icons.Rounded.ErrorOutline
    val notifications: ImageVector get() = Icons.Rounded.Notifications
    val theme: ImageVector get() = Icons.Rounded.Palette
    val profile: ImageVector get() = Icons.Rounded.AccountCircle
    val more: ImageVector get() = Icons.Rounded.MoreHoriz

    fun module(m: Module): ImageVector = when (m) {
        Module.TODAY -> Icons.Rounded.Home
        Module.CALENDAR -> Icons.Rounded.CalendarMonth
        Module.MESSAGES, Module.CHAT -> Icons.AutoMirrored.Rounded.Message
        Module.ANNOUNCEMENTS -> Icons.Rounded.Campaign
        Module.NOTIFICATIONS -> Icons.Rounded.Notifications
        Module.FEES -> Icons.Rounded.Payments
        Module.TIMETABLE -> Icons.Rounded.Schedule
        Module.HOMEWORK -> Icons.AutoMirrored.Rounded.MenuBook
        Module.CLASSES -> Icons.Rounded.Groups
        Module.ATTENDANCE -> Icons.Rounded.Checklist
        Module.APPROVALS, Module.EXPENSE_APPROVALS -> Icons.Rounded.TaskAlt
        Module.GRADES -> Icons.Rounded.School
        Module.DOCUMENTS, Module.POLICIES -> Icons.Rounded.Folder
        Module.SIGNATURES, Module.SEND_FOR_SIGNATURE -> Icons.Rounded.Draw
        Module.FORMS -> Icons.Rounded.Description
        Module.EXPENSES -> Icons.AutoMirrored.Rounded.ReceiptLong
        else -> Icons.Rounded.MoreHoriz
    }
}
