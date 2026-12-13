package com.freddyja.partyphotoshare

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.freddyja.partyphotoshare.ui.AppRoot
import com.freddyja.partyphotoshare.ui.AppViewModel
import com.freddyja.partyphotoshare.ui.theme.PartyPhotoShareTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PartyPhotoShareTheme {
                AppRoot(viewModel)
            }
        }
    }
}
