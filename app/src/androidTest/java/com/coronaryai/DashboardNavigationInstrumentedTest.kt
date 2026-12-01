package com.coronaryai

import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNode
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DashboardNavigationInstrumentedTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private fun openCard(title: String) {
        composeRule.onNode(hasText(title) and hasClickAction())
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("← بازگشت به داشبورد").assertExists()
    }

    private fun returnToDashboard() {
        composeRule.onNodeWithText("← بازگشت به داشبورد").performClick()
        composeRule.onNodeWithText("ورود تصاویر").assertExists()
    }

    @Test
    fun cameraCardOpensCameraPanelAndBackReturnsHome() {
        openCard("دوربین زنده")
        composeRule.onNodeWithText("دریافت تصویر زنده").assertExists()
        returnToDashboard()
    }

    @Test
    fun usbCardOpensLocalImportPanelAndBackReturnsHome() {
        openCard("ورود از USB")
        composeRule.onNodeWithText("ورود آنژیو از حافظه دستگاه").assertExists()
        returnToDashboard()
    }

    @Test
    fun dicomCardOpensLocalImportPanelAndBackReturnsHome() {
        openCard("ورود DICOM")
        composeRule.onNodeWithText("ورود آنژیو از حافظه دستگاه").assertExists()
        returnToDashboard()
    }

    @Test
    fun trainingCardOpensResearchDatasetPanelAndBackReturnsHome() {
        openCard("آموزش پژوهشی")
        composeRule.onNodeWithText("بسته‌بندی داده‌های تأییدشده").assertExists()
        returnToDashboard()
    }
}
