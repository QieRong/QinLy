package com.qinly.music.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.qinly.music.i18n.AppLanguage
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.components.Hairline
import com.qinly.music.ui.components.ThinScrollbar
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal const val USER_AGREEMENT_VERSION = 5
internal const val USER_AGREEMENT_ACCEPTED_VERSION = "accepted_user_agreement_version"

private val chineseAgreement = listOf(
    "软件性质与非商业声明" to "青律（Qinly）为独立开发的免费开源本地音频播放工具与技术学习演示程序，不含广告、会员收费、商业引流或任何形式的盈利变现。软件本身及作者不搭建、不托管、不存储、不维护、不分发任何音视频内容服务器或受版权保护的媒体文件。使用前请完整阅读并确认本协议；你可选择退出，也可随时在设置中查阅同一份正文。",
    "第三方音源、脚本与 24 小时删除" to "本软件默认仅提供本地音频播放与管理能力。所有外部音源通道、自定义配置及兼容解析脚本均由用户自主开启或自行从外部渠道导入，客户端仅按用户指令在本地执行解析与网络请求转发。通过任何第三方音源试听、缓存或下载的音频、歌词及封面数据，仅供个人临时学习与测试验证，用户须在获取或下载完成后 24 小时内自行彻底删除；如需长期保留、收藏或离线聆听，请支持正版并从正规授权渠道获取。严禁将本软件或第三方音源用于商业盈利、二次分发、公开传播、批量抓取或绕过版权保护与付费限制。",
    "知识产权与用户独立责任" to "全部音乐录音、歌词、专辑封面及相关元数据的著作权、邻接权及其他合法权益均归原权利人所有。能够搜索、试听、匹配或保存不代表取得任何形式的授权许可。因用户自行启用或导入第三方音源、超授权范围使用、未在 24 小时内删除下载内容或擅自对外传播所引发的任何侵权纠纷、行政处罚、索赔或损失，均属用户独立个人行为，全部法律责任由用户自行承担，与本软件作者及开源贡献者无关。",
    "权利人通知与配合移除" to "如任何版权方或权利人认为本开源项目中存在涉及自身合法权益的代码引用或默认配置，可通过开源仓库公开渠道提供权属说明与具体定位，开发者核实后将及时移除或断开相关代码。",
    "开源“按现状”无担保免责" to "本软件依据开源许可按“现状（AS IS）”提供，不作任何明示或默示担保（包括但不限于适销性、特定用途适用性、不中断及不侵权担保）。第三方结果可能包含不同录音、试听片段或不匹配的元数据，可用性随外部服务与网络变化。在适用法律允许的最大范围内，作者及贡献者不对因使用或无法使用本软件产生的直接、间接、附带或衍生损失承担责任；人身损害、因故意或重大过失造成的财产损失及其他依法不得免除或限制的法定责任，仍依适用法律处理。",
    "本地权限、隐私与数据安全" to "获得系统授权后，青律读取设备上的音频、曲目信息及用户选定的歌词目录，本地音频文件本身绝不随在线匹配请求上传。启用联网匹配或在线搜索时，仅向对应第三方发送必要的检索词与曲目元数据。执行删除本地文件、写入标签或覆盖恢复备份前请自行核对并保留备份。协议确认版本保存在本机，重要条款更新时将提示重新确认。",
)

private val englishAgreement = listOf(
    "Nature of software and non-commercial use" to "Qinly is an independently developed, free, open-source local audio player and technical study tool with no advertisements, paid memberships, commercial traffic diversion, or monetization of any kind. Neither the software nor its authors operate, host, store, maintain, or distribute any audio-video content servers or copyrighted media files. Read and confirm this agreement before use; you may exit now or review the same text in Settings at any time.",
    "Third-party sources, scripts, and 24-hour deletion" to "By default, Qinly provides local audio playback and management only. Any external source channel, custom configuration, or compatible parser script is enabled or imported solely by the user from external sources; the client only executes local parsing and forwards network requests upon user instruction. Any audio, lyrics, or artwork previewed, cached, or downloaded via third-party sources is strictly for temporary personal study and testing, and you must permanently delete it within 24 hours of retrieval or download. For long-term retention, collection, or offline listening, please support legitimate licensed channels. Commercial use, redistribution, public sharing, bulk scraping, or bypassing copyright or paywall protections is strictly prohibited.",
    "Intellectual property and sole user responsibility" to "All copyrights, neighboring rights, and other lawful rights in recordings, lyrics, artwork, and metadata belong exclusively to their respective rights holders. Finding, previewing, matching, or saving content does not grant any license. Any infringement claim, administrative penalty, demand, or loss arising from enabling or importing third-party sources, exceeding authorization, failing to delete downloaded files within 24 hours, or redistributing content is the user's sole independent act and legal responsibility, wholly unrelated to the authors and open-source contributors.",
    "Rights-holder notice and removal" to "If any copyright owner or rights holder believes any code reference or default configuration in this open-source project affects their lawful rights, please submit ownership details and exact locations through the public repository channel; upon verification, the maintainers will promptly remove or disconnect the relevant code.",
    "Open-source AS-IS disclaimer" to "This software is provided under its open-source license on an \"AS IS\" basis without warranties of any kind, express or implied, including merchantability, fitness for a particular purpose, uninterrupted availability, or non-infringement. Third-party results may contain mismatched recordings, short previews, or inaccurate metadata and may change at any time. To the maximum extent permitted by applicable law, the authors and contributors are not liable for any direct, indirect, incidental, or consequential damages arising out of the use or inability to use the software. Liability for personal injury, property loss caused by willful misconduct or gross negligence, and any statutory liability that cannot be excluded remains governed by applicable law.",
    "Local permissions, privacy, and data safety" to "With system permission, Qinly reads local audio, track metadata, and any lyrics folder you select; local audio files themselves are never uploaded with online matching requests. When online search or matching is enabled, only necessary search terms and track metadata are sent to the corresponding third-party service. Verify selections and keep backups before deleting local files, writing audio tags, or overwriting data during backup restore. The accepted agreement version is stored locally, and material updates will require renewed confirmation.",
)

@Composable
internal fun UserAgreementDialog(
    palette: Palette,
    lang: String,
    onDismiss: () -> Unit,
    onConfirm: (suspend () -> Boolean)? = null,
) {
    if (onConfirm != null) {
        // 首启沿用 Activity 的真实系统栏和输入法安全区，避免独立弹窗在三键导航下取不到底部高度。
        BackHandler(onBack = onDismiss)
        AgreementContent(palette, lang, onDismiss, onConfirm)
    } else {
        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnClickOutside = false,
            ),
        ) { AgreementContent(palette, lang, onDismiss, null) }
    }
}

@Composable
private fun AgreementContent(
    palette: Palette,
    lang: String,
    onDismiss: () -> Unit,
    onConfirm: (suspend () -> Boolean)?,
) {
    val s = LocalStrings.current
    val sections = if (AppLanguage.isChinese(lang)) chineseAgreement else englishAgreement
    BoxWithConstraints(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val panelHeight = maxHeight.coerceAtMost(680.dp)
        val scroll = rememberScrollState()
        var reachedEnd by rememberSaveable { mutableStateOf(false) }
        LaunchedEffect(scroll, onConfirm != null) {
            if (onConfirm != null && !reachedEnd) {
                snapshotFlow {
                    scroll.viewportSize > 0 && scroll.maxValue != Int.MAX_VALUE && scroll.value >= scroll.maxValue
                }.first { it }
                reachedEnd = true
            }
        }
            Surface(
                modifier = Modifier.widthIn(max = 520.dp).fillMaxWidth().heightIn(max = panelHeight),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Box(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 20.dp, vertical = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text(s.agreementTitle, Modifier.semantics { heading() },
                                style = AppTypography.titleLarge, color = palette.onBackground)
                            for ((heading, body) in sections) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(heading, Modifier.semantics { heading() }, style = AppTypography.titleMedium, color = palette.onBackground)
                                    Text(body, style = AppTypography.bodyMedium, color = palette.onBackground)
                                }
                            }
                        }
                        ThinScrollbar(scroll, palette, Modifier.align(Alignment.CenterEnd).padding(end = 4.dp))
                    }
                    Hairline(palette)
                    if (onConfirm != null) {
                        Box(Modifier.heightIn(max = panelHeight * 0.68f).verticalScroll(rememberScrollState())) {
                            AgreementConfirmation(palette, reachedEnd, onDismiss, onConfirm)
                        }
                    } else {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.align(Alignment.End).padding(horizontal = 12.dp, vertical = 4.dp).heightIn(min = 48.dp),
                        ) {
                            Text(s.close)
                        }
                    }
                }
            }
    }
}

@Composable
private fun AgreementConfirmation(
    palette: Palette,
    canEnter: Boolean,
    onDecline: () -> Unit,
    onConfirm: suspend () -> Boolean,
) {
    val s = LocalStrings.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var typed by rememberSaveable { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            value = typed,
            onValueChange = {
                typed = it
                failed = false
            },
            modifier = Modifier.fillMaxWidth(),
            enabled = canEnter && !saving,
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            label = { Text(if (canEnter) s.agreementInput else s.agreementReadToEnd) },
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = palette.onBackground, unfocusedTextColor = palette.onBackground,
                focusedBorderColor = palette.accent, unfocusedBorderColor = palette.divider,
                focusedLabelColor = palette.accent, unfocusedLabelColor = palette.onBackground,
                cursorColor = palette.accent,
            ),
        )
        if (failed) {
            Text(s.agreementSaveFailed, style = AppTypography.bodySmall, color = palette.onBackground)
        }
        val labelStyle = MaterialTheme.typography.labelLarge
        val padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
        @Composable fun decline(modifier: Modifier, singleLine: Boolean) {
            TextButton(enabled = !saving, onClick = onDecline, contentPadding = padding, modifier = modifier.heightIn(min = 48.dp)) {
                Text(
                    text = s.agreementDecline,
                    color = palette.onBackground,
                    style = labelStyle,
                    textAlign = TextAlign.Center,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    softWrap = !singleLine,
                )
            }
        }
        @Composable fun accept(modifier: Modifier, singleLine: Boolean) {
            Button(
                enabled = canEnter && !saving && typed == s.agreementPhrase,
                contentPadding = padding,
                modifier = modifier.heightIn(min = 48.dp),
                onClick = {
                    // 连点只允许当前一次写入，成功保存后才切到主页。
                    if (canEnter && !saving && typed == s.agreementPhrase) {
                        saving = true
                        keyboard?.hide()
                        focusManager.clearFocus()
                        scope.launch {
                            failed = !onConfirm()
                            saving = false
                        }
                    }
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent, contentColor = palette.onAccent,
                    disabledContainerColor = palette.divider, disabledContentColor = palette.onBackgroundMuted,
                ),
            ) {
                Text(
                    text = s.agreementContinue,
                    style = labelStyle,
                    textAlign = TextAlign.Center,
                    maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                    softWrap = !singleLine,
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val measure = rememberTextMeasurer()
            val density = LocalDensity.current
            val leftTextPx = measure.measure(s.agreementDecline, labelStyle, maxLines = 1, softWrap = false).size.width
            val rightTextPx = measure.measure(s.agreementContinue, labelStyle, maxLines = 1, softWrap = false).size.width
            val layout = computeAgreementButtonsLayout(
                leftTextPx = leftTextPx,
                rightTextPx = rightTextPx,
                maxWidthPx = constraints.maxWidth,
                horizontalPaddingPx = with(density) { 28.dp.roundToPx() },
                gapPx = with(density) { 10.dp.roundToPx() },
                minButtonPx = with(density) { 64.dp.roundToPx() },
            )
            if (!layout.stacked) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    decline(Modifier.weight(layout.leftMinPx.toFloat()), singleLine = true)
                    accept(Modifier.weight(layout.rightMinPx.toFloat()), singleLine = true)
                }
            } else {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    decline(Modifier.fillMaxWidth(), singleLine = false)
                    accept(Modifier.fillMaxWidth(), singleLine = false)
                }
            }
        }
    }
}

internal data class AgreementButtonsLayout(
    val stacked: Boolean,
    val leftMinPx: Int,
    val rightMinPx: Int,
)

/**
 * 协议双按钮自适应决策：按两按钮单行文本实测宽度、水平内边距及最小触控宽判断是否可并排；
 * 放不下时整组上下排列，避免出现最后一个字孤立换行或触控区收缩。
 */
internal fun computeAgreementButtonsLayout(
    leftTextPx: Int,
    rightTextPx: Int,
    maxWidthPx: Int,
    horizontalPaddingPx: Int,
    gapPx: Int,
    minButtonPx: Int,
): AgreementButtonsLayout {
    val left = maxOf(minButtonPx, leftTextPx + horizontalPaddingPx)
    val right = maxOf(minButtonPx, rightTextPx + horizontalPaddingPx)
    val stacked = left + right + gapPx > maxWidthPx
    return AgreementButtonsLayout(stacked = stacked, leftMinPx = left, rightMinPx = right)
}
