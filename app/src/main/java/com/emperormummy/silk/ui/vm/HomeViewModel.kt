package com.emperormummy.silk.ui.vm

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.emperormummy.silk.core.OutputItem
import com.emperormummy.silk.core.SilkCodec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 首页需要的聚合信息：两个目录的产物数量 + 最近一条解码结果。 */
data class HomeUiState(
    val decodedCount: Int = 0,
    val encodedCount: Int = 0,
    val latestDecoded: OutputItem? = null,
)

class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val codec = SilkCodec(application.applicationContext)

    private val _state = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val decoded = codec.listOutputs(encode = false)
            val encoded = codec.listOutputs(encode = true)
            _state.update {
                it.copy(
                    decodedCount = decoded.size,
                    encodedCount = encoded.size,
                    latestDecoded = decoded.firstOrNull(),
                )
            }
        }
    }
}
