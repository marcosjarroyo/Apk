package com.guidedview.reader

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.guidedview.reader.ui.ReaderScreen
import com.guidedview.reader.ui.theme.GuidedViewReaderTheme
import com.guidedview.reader.viewmodel.ReaderViewModel

class MainActivity : ComponentActivity() {

    private val viewModel: ReaderViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            GuidedViewReaderTheme {
                ReaderScreen(viewModel)
            }
        }
    }
}
