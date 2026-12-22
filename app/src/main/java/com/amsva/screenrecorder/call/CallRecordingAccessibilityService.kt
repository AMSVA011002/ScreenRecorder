package com.amsva.screenrecorder.call

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager

/**
 * Exists only so Android lets the recorder hear the microphone during calls.
 *
 * Since Android 10, ordinary apps receive silence from the microphone while a
 * phone or internet call is active. The audio policy makes an exception for an
 * app with an enabled accessibility service that records with VOICE_RECOGNITION.
 * This service asks for no events and cannot read the screen.
 */
class CallRecordingAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    companion object {
        /** Whether the user has turned the service on in Accessibility settings. */
        fun isEnabled(context: Context): Boolean =
            context.getSystemService(AccessibilityManager::class.java)
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any {
                    val service = it.resolveInfo.serviceInfo
                    service.packageName == context.packageName &&
                        service.name == CallRecordingAccessibilityService::class.java.name
                }
    }
}
