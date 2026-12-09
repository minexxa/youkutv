package com.youku.tv.ui

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.leanback.app.BrowseSupportFragment
import androidx.leanback.widget.*
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.youku.tv.R
import com.youku.tv.data.model.VideoCard
import com.youku.tv.data.repo.YoukuRepository

/** 宿主 Activity（FragmentActivity + Theme.Leanback，BrowseSupportFragment 不依赖 AppCompat） */
class HomeActivity : androidx.fragment.app.FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        android.util.Log.i("YoukuTV-START", "HomeActivity onCreate 进入")
        setContentView(R.layout.activity_home)
        if (supportFragmentManager.findFragmentById(R.id.homeContainer) == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.homeContainer, HomeFragment())
                .commit()
        }
    }
}

/** TV 首页：左侧分类导航 + 右侧横向海报墙 */
class HomeFragment : BrowseSupportFragment() {

    private val rowsAdapter = ArrayObjectAdapter(ListRowPresenter())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "优酷TV"
        adapter = rowsAdapter
        headersState = HEADERS_ENABLED
        isHeadersTransitionOnBackEnabled = true

        onItemViewClickedListener = OnItemViewClickedListener { _, item, _, _ ->
            if (item !is VideoCard) return@OnItemViewClickedListener
            val act = activity ?: return@OnItemViewClickedListener
            when (item.vid) {
                "login_entry" -> act.startActivity(Intent(act, LoginActivity::class.java))
                "search_entry" -> act.startActivity(Intent(act, SearchActivity::class.java))
                else -> act.startActivity(
                    Intent(act, DetailsActivity::class.java)
                        .putExtra("vid", item.vid)
                        .putExtra("title", item.title)
                        .putExtra("showId", item.showId)
                )
            }
        }

        loadRows()
    }

    private fun loadRows() {
        // 用 Fragment 自身 lifecycleScope（onCreate 阶段 viewLifecycleOwner 尚未就绪）
        lifecycleScope.launchWhenStarted {
            // 顶部入口行：搜索 / 登录
            val entryAdapter = ArrayObjectAdapter(CardPresenter())
            entryAdapter.add(VideoCard("搜索", "search_entry", null, null, "遥控器输入关键词"))
            entryAdapter.add(VideoCard(
                "登录/切换账号", "login_entry", null, null,
                if (com.youku.tv.auth.SessionManager.isLoggedIn()) "已登录" else "扫码登录优酷"
            ))
            rowsAdapter.add(ListRow(HeaderItem("入口"), entryAdapter))

            // 各分类海报墙（逐行懒加载，克制请求频率）
            for ((name, _) in YoukuRepository.categories) {
                val rowAdapter = ArrayObjectAdapter(CardPresenter())
                YoukuRepository.categoryCards(name).forEach { rowAdapter.add(it) }
                if (rowAdapter.size() > 0) rowsAdapter.add(ListRow(HeaderItem(name), rowAdapter))
            }
        }
    }
}

/** 海报卡片 Presenter */
class CardPresenter : Presenter() {

    override fun onCreateViewHolder(parent: ViewGroup): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_card, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(viewHolder: ViewHolder, item: Any) {
        val card = item as VideoCard
        val v = viewHolder.view
        v.findViewById<TextView>(R.id.tvTitle).text = card.title
        v.findViewById<TextView>(R.id.tvSub).text = card.sub.orEmpty()
        val iv = v.findViewById<ImageView>(R.id.ivPoster)
        card.poster?.let {
            Glide.with(iv.context).load(it).centerCrop().into(iv)
        } ?: iv.setImageResource(android.R.drawable.ic_menu_report_image)

        // TV 焦点动效：聚焦时放大，同时标题变橙色，遥控器操作一目了然
        v.onFocusChangeListener = android.view.View.OnFocusChangeListener { view, hasFocus ->
            val scale = if (hasFocus) 1.10f else 1.0f
            view.animate().scaleX(scale).scaleY(scale).setDuration(150).start()
            view.findViewById<TextView>(R.id.tvTitle).setTextColor(
                if (hasFocus) 0xFFFF5000.toInt() else 0xFFFFFFFF.toInt()
            )
        }
    }

    override fun onUnbindViewHolder(viewHolder: ViewHolder) {
        viewHolder.view.findViewById<ImageView>(R.id.ivPoster).setImageDrawable(null)
    }
}
