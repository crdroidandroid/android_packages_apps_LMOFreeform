/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package com.libremobileos.sidebar.ui.theme

import android.view.View
import com.android.internal.dynamicanimation.animation.DynamicAnimation
import com.android.internal.dynamicanimation.animation.SpringAnimation
import com.android.internal.dynamicanimation.animation.SpringForce

/** Material 3 Expressive springs for the sidebar views outside of Compose. */
object SidebarMotion {
    // Expressive default spatial spring, a little bounce for views coming in.
    private const val ENTER_STIFFNESS = 380f
    private const val ENTER_DAMPING = 0.8f
    // Standard default spatial spring, critically damped for views going away.
    private const val EXIT_STIFFNESS = 700f
    private const val EXIT_DAMPING = 1f

    fun translationXSpring(view: View): SpringAnimation =
        SpringAnimation(view, DynamicAnimation.TRANSLATION_X).setSpring(SpringForce())

    fun SpringAnimation.animateTo(target: Float, enter: Boolean) {
        spring
            .setStiffness(if (enter) ENTER_STIFFNESS else EXIT_STIFFNESS)
            .setDampingRatio(if (enter) ENTER_DAMPING else EXIT_DAMPING)
        animateToFinalPosition(target)
    }
}
