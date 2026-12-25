package com.qinly.music.i18n

import com.qinly.music.data.MusicSourceConfig
import com.qinly.music.data.PresetMusicFreePlugin
import com.qinly.music.data.SourceOption
import com.qinly.music.data.isMusicFreePlugin
import com.qinly.music.data.isOpenExtension

/** 音源管理、自定义解析源、多源匿名通道与发现空态的六语种文案（UI 绝不出现商业平台实名）。 */
internal data class SourceManageStrings(
    val lxBadge: String,
    val v1Badge: String,
    val lxImportedOk: String,
    val lxUpdatedOk: String,
    val lxOfflineInit: String,
    val refreshSources: String,
    val refreshingSources: String,
    val noRefreshableSources: String,
    val refreshSummary: (updated: Int, failed: Int) -> String,
    val restoreBuiltins: String,
    val builtinsRestored: String,
    val noOnlineSourceTitle: String,
    val noOnlineSourceHint: String,
    val openSourceManager: String,
    val linkPlaceholder: String,
    val deleteBuiltinMessage: String,
    val noPlaylists: String,
    val noDiscoverContent: String,
    val expandAll: String,
    val collapseAll: String,
    val needResolverHint: String,
    val saveAsPlaylist: String,
    val savedAsPlaylist: String,
    val favoriteAll: String,
    val favoritedAllCount: (Int) -> String,
    val alreadyAllFavorited: String,
    val platformLabel: (String) -> String,
    val poweredByLx: (String) -> String,
)

/**
 * 全站统一的曲库源显示名：
 * - 内置默认通道始终显示匿名代号（音源 A～F），严禁出现商业平台实名；
 * - 用户新导入的自定义音源直接显示其自身名称（空名时依次兜底域名或短码），不再编排无意义序号。
 */
internal fun AppStrings.catalogSourceLabel(config: MusicSourceConfig?): String {
    if (config == null) return musicSourceName(null)
    if (config.isBuiltin) {
        return config.platformCode?.let(sourceManage.platformLabel) ?: musicSourceName(config.displayCode)
    }
    if (config.isOpenExtension) return musicSourceName(config.displayCode)
    if (config.isMusicFreePlugin) {
        val preset = PresetMusicFreePlugin.find(config.id)
        if (preset != null) return sourceManagerExtras.presetPluginLabel(preset.code)
        return config.name.trim().ifEmpty { sourceManagerExtras.presetPluginLabel(config.displayCode) }
    }
    return config.name.trim().ifEmpty {
        config.displayHost.ifBlank { musicSourceName(config.displayCode) }
    }
}

private fun anonymousChannelCode(code: String): String = when (code.lowercase()) {
    "kw" -> "A"
    "wy" -> "B"
    "kg" -> "C"
    "orig" -> "D"
    "tx", "qq" -> "E"
    "mg" -> "F"
    else -> code.uppercase()
}

internal val AppStrings.sourceManage: SourceManageStrings
    get() = when (this) {
        ZhStrings -> SourceManageStrings(
            lxBadge = "JS",
            v1Badge = "JSON",
            lxImportedOk = "已导入（默认关闭）",
            lxUpdatedOk = "已更新",
            lxOfflineInit = "已保存（播歌时将自动重试初始化）",
            refreshSources = "更新音源",
            refreshingSources = "正在更新音源…",
            noRefreshableSources = "暂无可更新的链接音源",
            refreshSummary = { updated, failed ->
                if (failed == 0) "已更新 $updated 个音源" else "已更新 $updated 个，$failed 个失败"
            },
            restoreBuiltins = "恢复默认音源",
            builtinsRestored = "已恢复默认音源",
            noOnlineSourceTitle = "未开启在线音源",
            noOnlineSourceHint = "导入音源或开启内置音源后即可搜索、试听与下载",
            openSourceManager = "管理音源",
            linkPlaceholder = "粘贴 .js 或 .json 音源链接",
            deleteBuiltinMessage = "删除后不再显示，随时可在底部恢复。",
            noPlaylists = "暂无在线歌单",
            noDiscoverContent = "当前音源暂无在线榜单与歌单，可直接搜索歌曲或歌手",
            expandAll = "全部",
            collapseAll = "收起",
            needResolverHint = "无法直接播放，请导入解析源",
            saveAsPlaylist = "保存到我的歌单",
            savedAsPlaylist = "已保存到我的歌单",
            favoriteAll = "全部加入我喜欢",
            favoritedAllCount = { n -> "已收藏 $n 首到我喜欢" },
            alreadyAllFavorited = "列表曲目均已在我喜欢中",
            platformLabel = { code -> "音源 ${anonymousChannelCode(code)}" },
            poweredByLx = { name -> "解析：$name" },
        )
        ZhHantStrings -> SourceManageStrings(
            lxBadge = "JS",
            v1Badge = "JSON",
            lxImportedOk = "已匯入（預設關閉）",
            lxUpdatedOk = "已更新",
            lxOfflineInit = "已儲存（播放時將自動重試初始化）",
            refreshSources = "更新音源",
            refreshingSources = "正在更新音源…",
            noRefreshableSources = "暫無可更新的連結音源",
            refreshSummary = { updated, failed ->
                if (failed == 0) "已更新 $updated 個音源" else "已更新 $updated 個，$failed 個失敗"
            },
            restoreBuiltins = "恢復預設音源",
            builtinsRestored = "已恢復預設音源",
            noOnlineSourceTitle = "未開啟線上音源",
            noOnlineSourceHint = "匯入音源或開啟內建音源後即可搜尋、試聽與下載",
            openSourceManager = "管理音源",
            linkPlaceholder = "貼上 .js 或 .json 音源連結",
            deleteBuiltinMessage = "刪除後不再顯示，可隨時於底部恢復。",
            noPlaylists = "暫無線上歌單",
            noDiscoverContent = "目前音源暫無線上榜單與歌單，可直接搜尋歌曲或歌手",
            expandAll = "全部",
            collapseAll = "收合",
            needResolverHint = "無法直接播放，請匯入解析源",
            saveAsPlaylist = "儲存至我的歌單",
            savedAsPlaylist = "已儲存至我的歌單",
            favoriteAll = "全部加入我喜歡",
            favoritedAllCount = { n -> "已收藏 $n 首至我喜歡" },
            alreadyAllFavorited = "清單曲目均已在我喜歡中",
            platformLabel = { code -> "音源 ${anonymousChannelCode(code)}" },
            poweredByLx = { name -> "解析：$name" },
        )
        JaStrings -> SourceManageStrings(
            lxBadge = "JS",
            v1Badge = "JSON",
            lxImportedOk = "インポート完了（既定オフ）",
            lxUpdatedOk = "更新しました",
            lxOfflineInit = "保存済み（再生時に再試行します）",
            refreshSources = "音源を更新",
            refreshingSources = "音源を更新中…",
            noRefreshableSources = "更新可能なURL音源がありません",
            refreshSummary = { updated, failed ->
                if (failed == 0) "${updated}件の音源を更新しました" else "${updated}件更新・${failed}件失敗"
            },
            restoreBuiltins = "既定の音源を復元",
            builtinsRestored = "既定の音源を復元しました",
            noOnlineSourceTitle = "オンライン音源がオフです",
            noOnlineSourceHint = "音源をインポートまたは有効化してください",
            openSourceManager = "音源を管理",
            linkPlaceholder = ".js または .json の URL を貼り付け",
            deleteBuiltinMessage = "削除しても下部からいつでも復元できます。",
            noPlaylists = "オンラインプレイリストはありません",
            noDiscoverContent = "この音源にはランキングやプレイリストがありません。検索して再生できます",
            expandAll = "すべて",
            collapseAll = "折りたたむ",
            needResolverHint = "直接再生できません。解析音源を追加してください",
            saveAsPlaylist = "マイプレイリストに保存",
            savedAsPlaylist = "マイプレイリストに保存しました",
            favoriteAll = "すべてお気に入りに追加",
            favoritedAllCount = { n -> "${n}曲をお気に入りに追加しました" },
            alreadyAllFavorited = "すべてお気に入り済みです",
            platformLabel = { code -> "音源 ${anonymousChannelCode(code)}" },
            poweredByLx = { name -> "解析：$name" },
        )
        KoStrings -> SourceManageStrings(
            lxBadge = "JS",
            v1Badge = "JSON",
            lxImportedOk = "가져옴 (기본 꺼짐)",
            lxUpdatedOk = "업데이트했습니다",
            lxOfflineInit = "저장됨 (재생 시 재시도)",
            refreshSources = "음원 업데이트",
            refreshingSources = "음원 업데이트 중…",
            noRefreshableSources = "업데이트할 링크 음원이 없습니다",
            refreshSummary = { updated, failed ->
                if (failed == 0) "${updated}개 음원 업데이트됨" else "${updated}개 완료, ${failed}개 실패"
            },
            restoreBuiltins = "기본 음원 복원",
            builtinsRestored = "기본 음원이 복원되었습니다",
            noOnlineSourceTitle = "온라인 음원이 꺼져 있습니다",
            noOnlineSourceHint = "음원을 가져오거나 켜면 검색 및 재생이 가능합니다",
            openSourceManager = "음원 관리",
            linkPlaceholder = ".js 또는 .json 링크 붙여넣기",
            deleteBuiltinMessage = "삭제해도 하단에서 언제든 복원할 수 있습니다.",
            noPlaylists = "온라인 재생목록 없음",
            noDiscoverContent = "이 음원에는 차트와 재생목록이 없습니다. 직접 검색해 주세요",
            expandAll = "전체",
            collapseAll = "접기",
            needResolverHint = "바로 재생할 수 없습니다. 음원을 가져와 주세요",
            saveAsPlaylist = "내 재생목록에 저장",
            savedAsPlaylist = "내 재생목록에 저장했습니다",
            favoriteAll = "모두 좋아요에 추가",
            favoritedAllCount = { n -> "${n}곡을 좋아요에 추가했습니다" },
            alreadyAllFavorited = "이미 모두 좋아요에 있습니다",
            platformLabel = { code -> "음원 ${anonymousChannelCode(code)}" },
            poweredByLx = { name -> "해석: $name" },
        )
        EsStrings -> SourceManageStrings(
            lxBadge = "JS",
            v1Badge = "JSON",
            lxImportedOk = "Importada (desactivada por defecto)",
            lxUpdatedOk = "Actualizada",
            lxOfflineInit = "Guardada (reintentará al reproducir)",
            refreshSources = "Actualizar fuentes",
            refreshingSources = "Actualizando fuentes…",
            noRefreshableSources = "Sin fuentes por enlace para actualizar",
            refreshSummary = { updated, failed ->
                if (failed == 0) "$updated fuente(s) actualizada(s)" else "$updated actualizadas, $failed con error"
            },
            restoreBuiltins = "Restaurar fuentes",
            builtinsRestored = "Fuentes restauradas",
            noOnlineSourceTitle = "Sin fuentes activas",
            noOnlineSourceHint = "Importa o activa una fuente para buscar y reproducir",
            openSourceManager = "Gestionar fuentes",
            linkPlaceholder = "Pega un enlace .js o .json",
            deleteBuiltinMessage = "Puedes restaurarlas en cualquier momento abajo.",
            noPlaylists = "Sin listas en línea",
            noDiscoverContent = "Esta fuente no tiene listas disponibles. Usa la búsqueda directa",
            expandAll = "Ver todo",
            collapseAll = "Contraer",
            needResolverHint = "No se puede reproducir; importa una fuente",
            saveAsPlaylist = "Guardar en mis listas",
            savedAsPlaylist = "Guardada en mis listas",
            favoriteAll = "Añadir todo a favoritos",
            favoritedAllCount = { n -> "$n canción(es) añadidas a favoritos" },
            alreadyAllFavorited = "Todas ya están en favoritos",
            platformLabel = { code -> "Fuente ${anonymousChannelCode(code)}" },
            poweredByLx = { name -> "Motor: $name" },
        )
        else -> SourceManageStrings(
            lxBadge = "JS",
            v1Badge = "JSON",
            lxImportedOk = "Imported (disabled by default)",
            lxUpdatedOk = "Updated",
            lxOfflineInit = "Saved (will retry init on playback)",
            refreshSources = "Refresh sources",
            refreshingSources = "Refreshing sources…",
            noRefreshableSources = "No URL-based sources to update",
            refreshSummary = { updated, failed ->
                if (failed == 0) "Updated $updated source(s)" else "Updated $updated, $failed failed"
            },
            restoreBuiltins = "Restore built-in sources",
            builtinsRestored = "Built-in sources restored",
            noOnlineSourceTitle = "No online sources enabled",
            noOnlineSourceHint = "Import a source or enable a built-in channel to search and play",
            openSourceManager = "Manage sources",
            linkPlaceholder = "Paste .js or .json source URL",
            deleteBuiltinMessage = "You can restore default sources anytime below.",
            noPlaylists = "No online playlists",
            noDiscoverContent = "No charts or playlists on this source. Search tracks or artists directly",
            expandAll = "All",
            collapseAll = "Less",
            needResolverHint = "Cannot play directly; import a resolver source",
            saveAsPlaylist = "Save to my playlists",
            savedAsPlaylist = "Saved to my playlists",
            favoriteAll = "Favorite all tracks",
            favoritedAllCount = { n -> "Added $n track(s) to Favorites" },
            alreadyAllFavorited = "All tracks are already in Favorites",
            platformLabel = { code -> "Source ${anonymousChannelCode(code)}" },
            poweredByLx = { name -> "Resolver: $name" },
        )
    }

internal fun AppStrings.sourceOptionLabel(option: SourceOption): String {
    val raw = option.plugin?.let { p ->
        PresetMusicFreePlugin.find(p.id)?.let { sourceManagerExtras.presetPluginLabel(it.code) }
            ?: p.name.trim().ifEmpty { sourceManagerExtras.presetPluginLabel(p.displayCode) }
    } ?: option.resolver?.let { resolverName(it) } ?: catalogSourceLabel(option.config)
    val label = if (raw.matches(Regex("音源 [E-Z]"))) musicSourceName(raw.takeLast(1)) else raw
    return if (option.ordinal > 1) "$label · ${option.ordinal}" else label
}
