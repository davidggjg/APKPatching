package io.github.davidggjg.patchwork.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.engine.MadeKind
import io.github.davidggjg.patchwork.engine.MadePatch
import io.github.davidggjg.patchwork.engine.Nag
import io.github.davidggjg.patchwork.engine.PermissionGroup

// The patches that are made for an app, in the words of the user

@Composable
fun MadePatch.title(): String = when (kind) {
    MadeKind.ADS -> stringResource(R.string.made_ads, title.isolated())
    MadeKind.TRACKER -> stringResource(R.string.made_tracker, title.isolated())
    MadeKind.NAG -> stringResource(
        when (Nag.valueOf(target)) {
            Nag.ADS -> R.string.made_nag_ads
            Nag.RATE -> R.string.made_nag_rate
            Nag.PROMO -> R.string.made_nag_promo
            Nag.SURVEY -> R.string.made_nag_survey
            Nag.UPDATE -> R.string.made_nag_update
            Nag.NEWS -> R.string.made_nag_news
        }
    )
    MadeKind.PERMISSION -> stringResource(permission().first)
    MadeKind.SCREENSHOTS -> stringResource(R.string.made_screenshots)
    MadeKind.ROTATION -> stringResource(R.string.made_rotation)
    MadeKind.SPLIT_SCREEN -> stringResource(R.string.made_split)
    MadeKind.BOOT -> stringResource(R.string.made_boot)
    MadeKind.SWITCH -> stringResource(if (turnOn) R.string.made_switch_on else R.string.made_switch_off, title.isolated())
}

/** What to call the patch with the key [key], which says it all when it was [made] for the app. */
@Composable
fun patchName(key: String, made: Boolean): String =
    (if (made) MadePatch.of(key)?.let { if (it.kind == MadeKind.SWITCH) stringResource(R.string.made_switch, it.title.isolated()) else it.title() } else null)
        ?: translations().of(key) ?: key

/** What it does, and what else to expect of it. */
@Composable
fun MadePatch.text(): String = when (kind) {
    MadeKind.ADS -> stringResource(R.string.made_ads_text)
    MadeKind.TRACKER -> stringResource(R.string.made_tracker_text)
    MadeKind.NAG -> stringResource(
        when (Nag.valueOf(target)) {
            Nag.ADS -> R.string.made_nag_ads_text
            Nag.RATE -> R.string.made_nag_rate_text
            Nag.PROMO -> R.string.made_nag_promo_text
            Nag.SURVEY -> R.string.made_nag_survey_text
            Nag.UPDATE -> R.string.made_nag_update_text
            Nag.NEWS -> R.string.made_nag_news_text
        }
    )
    MadeKind.PERMISSION -> stringResource(permission().second)
    MadeKind.SCREENSHOTS -> stringResource(R.string.made_screenshots_text)
    MadeKind.ROTATION -> stringResource(R.string.made_rotation_text)
    MadeKind.SPLIT_SCREEN -> stringResource(R.string.made_split_text)
    MadeKind.BOOT -> stringResource(R.string.made_boot_text)
    MadeKind.SWITCH -> stringResource(
        when (target.substringBefore(':')) {
            "server" -> if (turnOn) R.string.made_server_on else R.string.made_server_off
            "setting" -> if (turnOn) R.string.made_setting_on else R.string.made_setting_off
            else -> if (turnOn) R.string.made_code_on else R.string.made_code_off
        }
    )
}

private fun MadePatch.permission(): Pair<Int, Int> = when (PermissionGroup.valueOf(target)) {
    PermissionGroup.AD_ID -> R.string.made_no_ad_id to R.string.made_no_ad_id_text
    PermissionGroup.LOCATION -> R.string.made_no_location to R.string.made_no_location_text
    PermissionGroup.CONTACTS -> R.string.made_no_contacts to R.string.made_no_contacts_text
    PermissionGroup.CAMERA -> R.string.made_no_camera to R.string.made_no_camera_text
    PermissionGroup.MICROPHONE -> R.string.made_no_microphone to R.string.made_no_microphone_text
    PermissionGroup.CALENDAR -> R.string.made_no_calendar to R.string.made_no_calendar_text
    PermissionGroup.SMS -> R.string.made_no_sms to R.string.made_no_sms_text
    PermissionGroup.CALLS -> R.string.made_no_calls to R.string.made_no_calls_text
    PermissionGroup.PHONE -> R.string.made_no_phone to R.string.made_no_phone_text
    PermissionGroup.ACTIVITY -> R.string.made_no_activity to R.string.made_no_activity_text
    PermissionGroup.NOTIFICATIONS -> R.string.made_no_notifications to R.string.made_no_notifications_text
}
