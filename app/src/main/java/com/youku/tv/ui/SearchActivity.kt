package com.youku.tv.ui

import android.os.Bundle
import android.view.KeyEvent
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.leanback.app.VerticalGridSupportFragment
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.GridItemDimensionsCalculator
import androidx.leanback.widget.OnItemViewClickedListener
import androidx.leanback.widget.VerticalGridPresenter
import androidx.lifecycle.lifecycleScope
import com.youku.tv.R
import com.youku.tv.data.repo.YoukuRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** TV 搜索页：遥控器输入（复用系统输入法），结果网格展示 */
class SearchActivity : AppCompatActivity() {

    private var gridFragment: VerticalGridSupportFragment? = null
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_search)

        val input = findViewById<EditText>(R.id.etKeyword)
        val hint = findViewById<TextView>(R.id.tvHint)

        val grid = VerticalGridSupportFragment()
        grid.setGridPresenter(VerticalGridPresenter().apply { numberOfColumns = 4 })
        val adapter = ArrayObjectAdapter(CardPresenter())
        grid.adapter = adapter
        grid.onItemViewClickedListener = OnItemViewClickedListener { _, item, _, _ ->
            if (item is com.youku.tv.data.model.VideoCard) {
                startActivity(android.content.Intent(this, DetailsActivity::class.java)
                    .putExtra("vid", item.vid).putExtra("title", item.title)
                    .putExtra("showId", item.showId))
            }
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.gridContainer, grid).commit()
        gridFragment = grid

        // 遥控器弹出软键盘输入；输入停顿 600ms 后自动搜索（防抖）
        input.setOnEditorActionListener { _, _, _ ->
            doSearch(input.text.toString().trim()); true
        }
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {}
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                val kw = s?.toString()?.trim().orEmpty()
                if (kw.length < 2) return
                searchJob?.cancel()
                searchJob = lifecycleScope.launch {
                    delay(600)
                    doSearch(kw)
                }
            }
        })
        hint.text = "按遥控器 OK 键调出键盘输入，自动搜索"
        input.requestFocus()
    }

    private fun doSearch(kw: String) {
        if (kw.isEmpty()) return
        lifecycleScope.launch {
            val grid = gridFragment ?: return@launch
            val adapter = grid.adapter as? ArrayObjectAdapter ?: return@launch
            adapter.clear()
            YoukuRepository.search(kw).forEach { adapter.add(it) }
        }
    }
}
