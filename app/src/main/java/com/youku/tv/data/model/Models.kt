package com.youku.tv.data.model

/** 影视卡片（列表/搜索/推荐通用） */
data class VideoCard(
    val title: String,
    val vid: String,          // 单集视频 id（v_show/id_XXX）
    val showId: String?,      // 剧集 id（有则可拉分集）
    val poster: String?,      // 海报图
    val sub: String? = null,  // 副标题/年份/热度
)

/** 剧集详情 */
data class VideoDetail(
    val title: String,
    val vid: String,
    val showId: String?,
    val poster: String?,
    val desc: String?,
    val score: String?,
    val episodes: List<Episode>,
)

/** 单集 */
data class Episode(val title: String, val vid: String)
