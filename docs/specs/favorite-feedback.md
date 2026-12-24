# 收藏反馈闭环 · 设计与实现

> 2026-11-15（2026-12-18 按现版复核）· 青律 Android（Compose）已实现；iOS / Flutter / React Native 为跨端参考实现要点。
> 关联：[AGENTS.md §3.5 交互反馈分级](../../AGENTS.md)、[music-source.md](music-source.md)。

## 1. 要解决的问题

原来点爱心只有一个「空心 ↔ 实心」的图标切换：

| 问题 | 后果 |
|---|---|
| 只有颜色变化 | 深色主题下那抹绿几乎看不出来，用户以为没点上，于是再点一次 |
| 没有文字回执 | 不知道是「已收藏」还是「已取消」，也不知道收藏进了哪个歌单 |
| 没有撤销 | 点错了只能再点一次，还得确认自己点的是同一首 |
| 连点无防护 | 快速点两下状态来回翻，写盘两次，最终状态取决于时序 |
| 失败无感 | 写盘失败（存储满、权限只读）界面照样显示已收藏，是个假状态 |

## 2. 状态机

```
                 点击（节流通过）
   Idle ──────────────────────────────► Optimistic
    ▲                                      │  立刻：图标翻转 + 90ms 放大 1.18 → 弹回
    │                                      │  语义 selected 同步、TalkBack 播报
    │                                      ▼
    │                              ┌───────────────┐
    │        写盘成功              │  commit()     │
    ├──────────────────────────────┤  写 SharedPrefs│
    │                              └───────────────┘
    │                                      │ 失败
    │        提示「已收藏到「我喜欢」」      ▼
    │        动作：撤销 / 查看          RolledBack
    │                                      │ 还原图标 + 提示「收藏失败，请重试」
    └──────────────────────────────────────┘
```

三条不变量：

1. **界面永不显示未落盘的状态**：写盘失败必须回滚，宁可显示「没收藏」也不显示假收藏。
2. **一次点击只产生一次写盘**：350ms 内同一首的后续点击直接丢弃。
3. **撤销走同一条写入口**：撤销不是「反向操作」，是带着相反 intent 再走一遍状态机，所以撤销失败也会回滚。

## 3. 时序（实测口径）

| 时间 | 发生什么 |
|---|---|
| 0ms | 按下：`favorites` 立刻翻转（乐观），图标形状 + 颜色同时变 |
| 0–90ms | 缩放 1 → 1.18（`LinearOutSlowInEasing`） |
| 90ms 起 | 弹性回 1（`DampingRatioMediumBouncy`），肉眼是「捏一下」 |
| 同帧 / IO | 后台/本地 prefs 落盘（`commit()` 返回真实结果，失败则回滚） |
| 同帧 | 底部胶囊升起：「已收藏到「我喜欢」」+「撤销」「查看」 |
| 3.2s | 无操作自动收起 |

失败分支：写盘返回 false → 图标在下一帧回滚 → 胶囊换成「收藏失败，请重试」+「重试」。

## 4. 交互细节

| 场景 | 行为 | 为什么 |
|---|---|---|
| 轻提示位置 | 底部居中、自适应避让导航栏与迷你条（手机竖屏高出迷你条，平板无底栏按 `72dp` 避让） | 不遮挡播放控制，也不挡列表最后一行 |
| 提示样式 | 浅色反色胶囊（底 `onBackground`、字 `background`）；深色低对比柔炭浮层（`surfaceContainerHigh` + `1dp divider` 描边，最大宽 `364dp`） | 深浅两套色板均高对比且护眼克制，无刺眼纯白块 |
| 动作 | 「撤销」「查看」 | 撤销是给「手滑」的出口；查看直接进收藏页 |
| 连点 | 350ms 内只算一次，最终状态 = 第一次点击的意图 | 逐次翻转会看到图标来回闪，且最终状态不可预测 |
| 列表项 | 收藏页每行右侧实心心形，点掉即行消失 | 局部反馈，不用跑到播放页 |
| 播放页 | 心形 48dp 命中区、24dp 图标 | 触控达标，图标不糊 |
| 无障碍 | 图标 `selected` 语义 + 浮层 `LiveRegionMode.Polite` + 点击后 `TYPE_ANNOUNCEMENT` 播报「已收藏 / 已取消收藏」 | TalkBack 用户拿不到视觉反馈，必须能听见 |
| 首次进入 | 不播弹跳动效 | 一进播放页心自己跳一下很像 bug |

## 5. Android（Compose）实现

| 文件 | 职责 |
|---|---|
| `ui/Hints.kt` | 全局轻提示状态（只保留最新一条，带 id 防串台） |
| `ui/components/HintCapsule.kt` | 胶囊 UI、进场/退场动画、3.2s 自动收起 |
| `ui/components/FavoriteButton.kt` | 心形按钮：形状 + 颜色 + 弹跳 + `selected` 语义 |
| `ui/FavoriteFeedback.kt` | 350ms 节流、TalkBack 播报 |
| `data/AppPrefs.kt` | `setFavorite(id, favorite)` 用 `commit()` 返回真实结果 |
| `MainActivity.kt` | 乐观更新 → 写盘 → 回滚 / 提示 / 撤销 / 查看 |
| `ui/screens/PlayerScreen.kt` | 播放页心形换成 `FavoriteButton` |
| `ui/screens/FavoritesScreen.kt` | 列表行内取消收藏 |
| `AppShell.kt` | 顶层挂 `HintHost`，压在所有页面与播放层之上 |

## 6. 其它平台实现要点

### 6.1 iOS · SwiftUI

```swift
@State private var isFavorite = false
@State private var pending = false
@State private var toast: String?

Button {
    guard !pending else { return }        // 节流
    pending = true
    let next = !isFavorite
    withAnimation(.interpolatingSpring(stiffness: 300, damping: 18)) { isFavorite = next }  // 乐观 + 弹性
    UIImpactFeedbackGenerator(style: .light).impactOccurred()
    Task {
        do {
            try await store.setFavorite(id, next)
            UIAccessibility.post(notification: .announcement, argument: next ? "已收藏" : "已取消收藏")
            toast = next ? "已收藏到「我喜欢」" : "已取消收藏"
        } catch {
            withAnimation { isFavorite = !next }   // 回滚
            UIAccessibility.post(notification: .announcement, argument: "收藏失败，请重试")
        }
        pending = false
    }
} label: {
    Image(systemName: isFavorite ? "heart.fill" : "heart")
        .scaleEffect(isFavorite ? 1.0 : 1.0)   // 弹性交给 withAnimation
        .accessibilityAddTraits(isFavorite ? [.isSelected] : [])
}
```

- 提示用 `.overlay(alignment: .bottom)` + `.transition(.move(edge: .bottom).combined(with: .opacity))`，`Task.sleep` 3.2s 后清空；不要用 `UIAlertController`。
- 撤销/查看用胶囊里的两个 `Button`，文字不要超过两个词。
- 节流用 `pending` 布尔 + 时间戳（`CACurrentMediaTime()`），不要只靠 `isEnabled`。

### 6.2 Flutter

```dart
bool _fav = false;
DateTime _lastTap = DateTime.fromMillisecondsSinceEpoch(0);

void _toggle() {
  final now = DateTime.now();
  if (now.difference(_lastTap).inMilliseconds < 350) return;
  _lastTap = now;
  final next = !_fav;
  setState(() => _fav = next);                       // 乐观
  HapticFeedback.lightImpact();
  api.setFavorite(id, next).then((ok) {
    if (!ok) { setState(() => _fav = !next); _toast("收藏失败，请重试"); return; }
    SemanticsService.announce(next ? "已收藏" : "已取消收藏", TextDirection.ltr);
    _toast(next ? "已收藏到「我喜欢」" : "已取消收藏", undo: () => _toggle());
  });
}
```

- 图标：`AnimatedScale(scale: _fav ? 1.0 : 1.0)` 不够，用 `AnimationController` + `Tween(1.0 → 1.18 → 1.0)` 或 `ScaleTransition`，90ms 去 + 弹性回。
- 语义：`Semantics(selected: _fav, button: true, label: _fav ? "取消收藏" : "收藏")`。
- 提示：`ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: ..., action: SnackBarAction(label: "撤销", onPressed: ...), behavior: SnackBarBehavior.floating, duration: Duration(milliseconds: 3200)))`。
- 列表项用 `InkWell` + 行内 `IconButton`，不要弹 Dialog。

### 6.3 React Native

```tsx
const [fav, setFav] = useState(isFavorite);
const [pending, setPending] = useState(false);
const scale = useRef(new Animated.Value(1)).current;

const toggle = async () => {
  if (pending) return;
  setPending(true);
  const next = !fav;
  setFav(next);                                   // 乐观
  Animated.sequence([
    Animated.timing(scale, { toValue: 1.18, duration: 90, useNativeDriver: true }),
    Animated.spring(scale, { toValue: 1, friction: 4, useNativeDriver: true }),
  ]).start();
  try {
    await store.setFavorite(id, next);
    AccessibilityInfo.announceForAccessibility(next ? "已收藏" : "已取消收藏");
    showToast(next ? "已收藏到「我喜欢」" : "已取消收藏", {
      actions: [{ label: "撤销", onPress: () => toggle() }, { label: "查看", onPress: goFavorites }],
    });
  } catch {
    setFav(!next);                                // 回滚
    showToast("收藏失败，请重试", { actions: [{ label: "重试", onPress: toggle }] });
  } finally { setPending(false); }
};
```

- `accessibilityState={{ selected: fav }}` + `accessibilityRole="button"`。
- 提示不要用系统 `ToastAndroid`（不能带按钮、iOS 没有），自绘 `<Animated.View>` 底部浮层。
- 节流除了 `pending` 还要记时间戳，防止「失败回滚后立刻连点」。

## 7. 离线 / 未登录

青律目前的收藏是**纯本地**（SharedPreferences），不依赖网络，所以离线不影响收藏，也不存在「未登录」。
如果将来收藏上云，状态机加两个状态即可：

| 情况 | 处理 |
|---|---|
| 离线 | 乐观更新 + 本地先写 → 状态 `PendingSync`，胶囊文案「已收藏到本地，联网后同步」 |
| 未登录 | 不进乐观状态，直接提示「登录后可以收藏」+「去登录」，图标保持原样 |
| 同步失败 | 回滚到同步前状态并提示，不要在云端和本地留两份不一致的数据 |

## 8. 验收清单

| # | 判据 | 怎么验 |
|---|---|---|
| 1 | 点击 100ms 内有可见反馈 | 慢动作录屏（120fps）看第一帧是否已变形状 |
| 2 | 只有形变没有闪烁 | 连点 10 次，图标不应出现「翻回来又翻过去」的抖 |
| 3 | 成功有文字回执 | 胶囊出现「已收藏到「我喜欢」」 |
| 4 | 可撤销 | 点「撤销」→ 图标回空心 → 提示「已取消收藏」 |
| 5 | 可查看 | 点「查看」→ 进收藏页且该曲在列表里 |
| 6 | 失败可回滚 | 关掉写盘（只读文件 / 注入失败）→ 图标回滚 + 提示「收藏失败，请重试」 |
| 7 | 连点最终状态一致 | 连点 5 次后状态 = 第 1 次点击的意图，写盘只发生 1 次 |
| 8 | 无障碍 | 开 TalkBack：焦点有「已选中」语义，点击后听到播报 |
| 9 | 播放不中断 | 播放中收藏/取消收藏，进度与出声不被打断 |
| 10 | 深浅两套 | 胶囊、图标、选中态在两套色板下都看得出 |
| 11 | 列表局部反馈 | 收藏页点掉心形，行消失、列表不跳、胶囊可撤销 |
| 12 | 不遮挡 | 胶囊不压迷你条、不压列表最后一行 |

## 9. 已知取舍

- **提示只保留最新一条**：连点两首不同的歌，只显示最后一次，不做队列堆叠。堆叠会盖住半个屏幕。
- **撤销后不再提供「撤销」**：避免无限来回；取消收藏的提示也只给「查看」。
- **节流 350ms** 比动效 90ms 长，保证动效播完之前不会触发第二次。
