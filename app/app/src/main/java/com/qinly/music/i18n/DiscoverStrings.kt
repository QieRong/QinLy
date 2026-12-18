package com.qinly.music.i18n

internal data class DiscoverStrings(val charts: String, val loadFailed: String, val loadMore: String)

internal val AppStrings.discover: DiscoverStrings
    get() = when (this) {
        ZhStrings -> DiscoverStrings("热门榜单", "暂时无法加载，请检查网络后重试", "加载更多")
        ZhHantStrings -> DiscoverStrings("熱門榜單", "暫時無法載入，請檢查網路後重試", "載入更多")
        JaStrings -> DiscoverStrings("人気ランキング", "ネットワークを確認して再試行してください", "さらに読み込む")
        KoStrings -> DiscoverStrings("인기 차트", "네트워크를 확인하고 다시 시도하세요", "더 보기")
        EsStrings -> DiscoverStrings("Listas populares", "Comprueba la conexión e inténtalo de nuevo", "Cargar más")
        else -> DiscoverStrings("Top charts", "Check your connection and try again", "Load more")
    }
