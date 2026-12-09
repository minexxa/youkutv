package com.youku.tv.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.leanback.widget.HeaderItem
import androidx.leanback.widget.ListRow
import androidx.leanback.widget.ArrayObjectAdapter
import androidx.leanback.widget.ListRowPresenter
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.youku.tv.R
import com.youku.tv.data.db.AppDatabase
import com.youku.tv.data.db.FavoriteEntity
import com.youku.tv.data.model.Episode
import com.youku.tv.data.repo.YoukuRepository
import com.youku.tv.playback.PlaybackActivity
import kotlinx.coroutines.launch

/** 详情页：标题/简介/评分 + 剧集列表（遥控器上下选择，OK 播放） */
class DetailsActivity : FragmentActivity() {

    private var vid: String = ""
    private var title: String = ""
    private var showId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_details)

        vid = intent.getStringExtra("vid") ?: return
        title = intent.getStringExtra("title") ?: ""
        showId = intent.getStringExtra("showId")

        val tvTitle = findViewById<TextView>(R.id.tvTitle)
        val tvDesc = findViewById<TextView>(R.id.tvDesc)
        val tvScore = findViewById<TextView>(R.id.tvScore)
        val tvPlay = findViewById<TextView>(R.id.tvPlay)
        val tvFav = findViewById<TextView>(R.id.tvFav)
        val recycler = findViewById<RecyclerView>(R.id.rvEpisodes)

        lifecycleScope.launch {
            val detail = YoukuRepository.detail(vid, title)
            tvTitle.text = detail?.title ?: title
            tvDesc.text = detail?.desc ?: ""
            tvScore.text = detail?.score?.let { "评分 $it" } ?: ""
            val episodes = detail?.episodes ?: emptyList()

            tvPlay.setOnClickListener {
                PlaybackActivity.start(this@DetailsActivity, vid, tvTitle.text.toString())
            }
            tvFav.setOnClickListener {
                val fav = FavoriteEntity(vid, tvTitle.text.toString(), detail?.poster, detail?.showId,
                    System.currentTimeMillis())
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    AppDatabase.get(this@DetailsActivity).favoriteDao().upsert(fav)
                }
                tvFav.text = "✓ 已收藏"
            }

            // 剧集列表（单集视频则只显示一项）
            val list = if (episodes.isEmpty()) listOf(Episode("立即播放", vid)) else episodes
            recycler.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(
                this@DetailsActivity, androidx.recyclerview.widget.LinearLayoutManager.HORIZONTAL, false)
            recycler.adapter = object : RecyclerView.Adapter<EpViewHolder>() {
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = EpViewHolder(
                    LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false))
                override fun getItemCount() = list.size
                override fun onBindViewHolder(h: EpViewHolder, pos: Int) {
                    h.tv.text = list[pos].title
                    h.itemView.setOnClickListener {
                        PlaybackActivity.start(this@DetailsActivity, list[pos].vid, tvTitle.text.toString())
                    }
                    // TV 焦点动效：聚焦放大 + 文字变橙
                    h.itemView.onFocusChangeListener =
                        android.view.View.OnFocusChangeListener { view, hasFocus ->
                            val scale = if (hasFocus) 1.10f else 1.0f
                            view.animate().scaleX(scale).scaleY(scale).setDuration(150).start()
                            h.tv.setTextColor(
                                if (hasFocus) 0xFFFF5000.toInt() else 0xFFFFFFFF.toInt()
                            )
                        }
                }
            }
        }
    }
}

class EpViewHolder(view: android.view.View) : RecyclerView.ViewHolder(view) {
    val tv: TextView = view.findViewById(R.id.tvEpisode)
}
