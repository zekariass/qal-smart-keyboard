package com.qalsmartkeyboard.ime

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.qalsmartkeyboard.ime.ai.AiAvailability
import com.qalsmartkeyboard.ime.ai.AiBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The compact monetisation strip: backend rank/balance only, no guest special case, no animation or extra height. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class MonetisationBannerViewTest {
    private val ctx = RuntimeEnvironment.getApplication()
    private val d = ctx.resources.displayMetrics.density

    @Test fun unknownOrPremiumEntitlementHidesTheStrip() {
        assertNull(MonetisationBannerState.of(null))
        assertNull(MonetisationBannerState.of(AiAvailability()))
        assertNull(MonetisationBannerState.of(AiAvailability(creditBalance = 10)))
        assertNull(MonetisationBannerState.of(AiAvailability(planRank = 1, creditBalance = 10)))
        assertNull(MonetisationBannerState.of(AiAvailability(planRank = 10, creditBalance = 0)))
    }

    @Test fun freeAndGuestPlansUseTheSameCreditRules() {
        val free = MonetisationBannerState.of(AiAvailability(planRank = 0, creditBalance = 7))!!
        val guest = MonetisationBannerState.of(AiAvailability(planRank = -10, creditBalance = 7))!!
        assertEquals(MonetisationBannerKind.CREDIT_BALANCE, free.kind)
        assertEquals(free, guest)
        val empty = MonetisationBannerState.of(AiAvailability(planRank = -10, creditBalance = 0))!!
        assertEquals(MonetisationBannerKind.NO_CREDITS, empty.kind)
    }

    @Test fun offlineCachedStateStillRendersWithoutGuessing() {
        val stale = MonetisationBannerState.of(AiAvailability(block = AiBlock.OFFLINE, planRank = 0, creditBalance = 3))!!
        assertEquals(MonetisationBannerKind.CREDIT_BALANCE, stale.kind)
        assertNull(MonetisationBannerState.of(AiAvailability(block = AiBlock.OFFLINE, planRank = 0, creditBalance = null)))
    }

    @Test fun theStripIsOne36dpRowAndItsOnlyActionOpensPlans() {
        val v = MonetisationBannerView(ctx)
        var opened = 0
        v.onOpenPlans = { opened++ }
        v.bind(AiAvailability(planRank = 0, creditBalance = 12))
        val w = (411 * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        assertEquals(View.VISIBLE, v.visibility)
        assertEquals((MonetisationBannerView.HEIGHT_DP * d).toInt(), v.measuredHeight)
        assertTrue(v.contentDescription.toString().contains("12"))
        assertTrue(v.contentDescription.toString().contains(ctx.getString(R.string.ai_link_upgrade)))
        v.performClick()
        assertEquals(1, opened)
    }

    @Test fun theInsetCardAndPlansButtonHaveDeliberatePadding() {
        val v = MonetisationBannerView(ctx)
        v.bind(AiAvailability(planRank = 0, creditBalance = 3))
        val w = (411 * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        val card = v.getChildAt(0) as LinearLayout
        val button = card.getChildAt(2) as TextView
        assertEquals((7 * d).toInt(), v.paddingStart)
        assertEquals((4 * d).toInt(), v.paddingTop)
        assertEquals((4 * d).toInt(), v.paddingBottom)
        assertEquals((10 * d).toInt(), card.paddingStart)
        assertEquals((5 * d).toInt(), card.paddingEnd)
        assertEquals((28 * d).toInt(), button.layoutParams.height)
        assertEquals((13 * d).toInt(), button.paddingStart)
        assertEquals((13 * d).toInt(), button.paddingEnd)
        assertEquals((72 * d).toInt(), button.minWidth)
    }

    @Test fun zeroCreditsExplainsPremiumAndCreditPurchaseAndPremiumHidesImmediately() {
        val v = MonetisationBannerView(ctx)
        v.bind(AiAvailability(planRank = 0, creditBalance = 0))
        assertEquals(View.VISIBLE, v.visibility)
        assertTrue(v.contentDescription.toString().contains(ctx.getString(R.string.monetisation_no_credits_message)))
        v.bind(AiAvailability(planRank = 10, creditBalance = 0))
        assertEquals(View.GONE, v.visibility)
    }

    @Test fun anUnchangedStateRequestsNoLayout() {
        val v = MonetisationBannerView(ctx)
        v.bind(AiAvailability(planRank = 0, creditBalance = 12))
        val w = (411 * d).toInt()
        v.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
        assertFalse(v.isLayoutRequested)
        v.bind(AiAvailability(planRank = 0, creditBalance = 12))
        assertFalse(v.isLayoutRequested)
        assertEquals(View.VISIBLE, v.visibility)
        v.bind(AiAvailability(planRank = 0, creditBalance = 11))
        assertTrue(v.contentDescription.toString().contains("11"))
    }

    @Test fun noStripInSensitiveFieldsOrInLandscape() {
        fun p(type: Int, options: Int = 0) = InputProfile.from(type, options, false, 0)
        val text = p(InputType.TYPE_CLASS_TEXT)
        assertTrue(MonetisationBannerView.allowedIn(text, landscape = false))
        assertFalse(MonetisationBannerView.allowedIn(text, landscape = true))
        for (sensitive in listOf(
            p(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD),
            p(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD),
            p(InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING),
        )) {
            assertFalse(MonetisationBannerView.allowedIn(sensitive, landscape = false))
        }
    }
}
