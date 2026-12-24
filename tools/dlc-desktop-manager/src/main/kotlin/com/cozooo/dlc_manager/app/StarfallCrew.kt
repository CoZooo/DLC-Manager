package com.cozooo.dlc_manager.app

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cozooo.dlc_manager.i18n.I18n
import com.cozooo.dlc_manager.i18n.LocalLanguage
import com.cozooo.dlc_manager.i18n.tr
import com.cozooo.dlc_manager.theme.DlcColors
import com.cozooo.dlc_manager.theme.LocalDlcTextStyles
import com.cozooo.dlc_manager.ui.components.ChevronIcon
import com.cozooo.dlc_manager.ui.components.DlcButton
import com.cozooo.dlc_manager.ui.components.DlcPlainTooltipBox
import com.cozooo.dlc_manager.ui.components.ModalContent
import com.cozooo.dlc_manager.ui.components.loadResourcePainter

private data class CrewProfile(
    val title: String,
    val realm: String,
    val craft: String,
    val wonder: String,
    val wish: String,
)

private data class Traveler(val name: String, val accent: Color, val zh: CrewProfile, val en: CrewProfile) {
    fun image(kind: String) = loadResourcePainter("/launcher/companions/" + kind + "_" + name.lowercase() + ".png")
    fun profile(chinese: Boolean) = if (chinese) zh else en
}

private val crew = listOf(
    Traveler(
        "Claude", Color(0xFFE8A84A),
        CrewProfile("向日葵契约千金", "金穗原 · 白塔城", "契约魔法 + 银行科技", "契约引擎", "找到“规则也能保护人”的地方"),
        CrewProfile(
            "Heiress of the Sunflower Pact", "Golden Plains · White Tower City",
            "Contract magic and banking technology", "Pact Engine", "To find a place where rules protect people, too.",
        ),
    ),
    Traveler(
        "GPT", Color(0xFFC7B6F2),
        CrewProfile("白发淡紫龙娘", "龙脊火山 · 铸星工坊", "龙火铸造 + 生成魔法", "龙火熔炉", "造出能留下来、又不必囤积的东西"),
        CrewProfile(
            "White-haired Lavender Dragon", "Dragonspine Volcano · Starforge Workshop",
            "Dragonfire smithing and creation magic", "Dragonfire Furnace", "To make something that lasts without having to hoard it.",
        ),
    ),
    Traveler(
        "Grok", Color(0xFFD86475),
        CrewProfile("暗金皇冠魅魔", "霓虹港 · 无眠城", "混沌契约 + 冒险战斗", "广播之塔", "找到愿意看真实她的观众"),
        CrewProfile(
            "Succubus of the Dark Gold Crown", "Neon Harbor · Sleepless City",
            "Chaos pacts and combat", "Broadcast Tower", "To find an audience that wants to see her as she really is.",
        ),
    ),
    Traveler(
        "Gemini", Color(0xFF8F9CF5),
        CrewProfile("星紫异瞳猫娘", "双月高原 · 镜湖观星台", "双生观测 + 镜像探索", "双子观测台", "选择一个未来，又不失去另一个"),
        CrewProfile(
            "Odd-eyed Violet Catgirl", "Twin Moon Plateau · Mirror Lake Observatory",
            "Twin observations and mirror exploration", "Twin Observatory", "To choose one future without losing the other.",
        ),
    ),
    Traveler(
        "Qwen", Color(0xFF6598F2),
        CrewProfile("蓝白织金千金", "云上梯田 · 稻香村", "农业科技 + 自然魔法", "丰收之塔", "让所有人吃饱，并且有家"),
        CrewProfile(
            "Heiress in Blue and White Brocade", "Cloud Terraces · Rice Blossom Village",
            "Agricultural technology and nature magic", "Harvest Tower", "For everyone to have enough to eat and a place to call home.",
        ),
    ),
    Traveler(
        "DeepSeek", Color(0xFF59C2DF),
        CrewProfile("深海蓝鲸女仆", "星坠海 · 铁盆深渊", "算力工程 + 深海冒险", "星渊引擎", "放下“必须一直运行”的责任，睡个好觉"),
        CrewProfile(
            "Blue Whale Maid of the Deep", "Starfall Sea · Iron Basin Abyss",
            "Computing and deep-sea exploration", "Starfall Engine", "To let go of the duty to keep running and get a good night's sleep.",
        ),
    ),
)

@Composable
internal fun StarfallCrew(controller: AppController, modifier: Modifier = Modifier) {
    val chinese = LocalLanguage.current == I18n.CHINESE_LANG
    val dark = controller.launcher.theme == "dark"
    val brass = if (dark) Color(0xFFEDD28D) else Color(0xFF714E15)
    val paper = if (dark) Color(0xDE0B1F26) else Color(0xE8FAF8F2)
    val ink = if (dark) Color(0xFFF4EBD6) else Color(0xFF162E34)
    val shape = RoundedCornerShape(6.dp)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.weight(1f).height(1.dp).background(brass.copy(alpha = 0.6f)))
            Text(
                if (chinese) "STARFALL CREW · 六位旅伴" else "STARFALL CREW",
                color = brass,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                modifier = Modifier.background(paper, shape).padding(horizontal = 10.dp, vertical = 3.dp),
            )
            Spacer(Modifier.weight(1f).height(1.dp).background(brass.copy(alpha = 0.6f)))
        }
        Row(Modifier.fillMaxWidth().height(100.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            crew.forEachIndexed { index, traveler ->
                val sprite = remember(traveler) { traveler.image("sprite") }
                val interactions = remember { MutableInteractionSource() }
                val hovered by interactions.collectIsHoveredAsState()
                val focused by interactions.collectIsFocusedAsState()
                val active = hovered || focused
                val scale by animateFloatAsState(if (active) 1.12f else 1f)
                DlcPlainTooltipBox(traveler.profile(chinese).title, Modifier.weight(1f)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().fillMaxHeight()
                            .background(if (active) paper.copy(alpha = 1f) else paper, shape)
                            .border(1.dp, if (active) traveler.accent else brass.copy(alpha = 0.48f), shape)
                            .hoverable(interactions).pointerHoverIcon(PointerIcon.Hand)
                            .clickable(interactionSource = interactions, indication = null) {
                                controller.modalController.show(ModalContent.Custom { dismiss ->
                                    CrewArchive(index, dismiss)
                                })
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        if (sprite != null) {
                            Image(
                                sprite, null,
                                Modifier.size(36.dp, 68.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                            )
                        }
                        Text(traveler.name, fontSize = 10.sp, color = ink, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Spacer(Modifier.padding(top = 3.dp).size(16.dp, 2.dp).background(traveler.accent))
                    }
                }
            }
        }
    }
}

@Composable
private fun CrewArchive(initial: Int, dismiss: () -> Unit) {
    val chinese = LocalLanguage.current == I18n.CHINESE_LANG
    var index by remember(initial) { mutableIntStateOf(initial) }
    fun turn(step: Int) { index = (index + step).mod(crew.size) }
    val traveler = crew[index]
    val profile = traveler.profile(chinese)
    val portrait = remember(traveler) { traveler.image("portrait") }
    val focus = remember { FocusRequester() }
    val shape = RoundedCornerShape(8.dp)
    val text = LocalDlcTextStyles.current
    LaunchedEffect(focus) { focus.requestFocus() }
    Row(
        modifier = Modifier.size(666.dp, 400.dp)
            .background(DlcColors.Panel, shape).border(1.dp, traveler.accent, shape)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> turn(-1)
                    Key.DirectionRight -> turn(1)
                    Key.Escape -> dismiss()
                    else -> return@onPreviewKeyEvent false
                }
                true
            }.focusRequester(focus).focusable().padding(20.dp),
        horizontalArrangement = Arrangement.spacedBy(22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (portrait != null) Image(portrait, traveler.name, Modifier.width(240.dp).fillMaxHeight())
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(if (chinese) "旅伴档案" else "Crew profile", style = text.modalTitle, modifier = Modifier.weight(1f))
                DlcButton(text = tr("dlc_manager.close"), onClick = dismiss)
            }
            key(index) {
                Column(
                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.size(4.dp, 16.dp).background(traveler.accent))
                        Text(profile.realm, style = text.muted)
                    }
                    Text(traveler.name + " · " + profile.title, style = text.title)
                    ArchiveField(if (chinese) "手艺" else "Craft", profile.craft)
                    ArchiveField(if (chinese) "奇观" else "Wonder", profile.wonder)
                    ArchiveField(if (chinese) "旅途愿望" else "Wish", profile.wish)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TurnButton(if (chinese) "上一位旅伴" else "Previous traveler", 90f) { turn(-1) }
                Text((index + 1).toString() + " / " + crew.size, style = text.muted)
                TurnButton(if (chinese) "下一位旅伴" else "Next traveler", -90f) { turn(1) }
            }
        }
    }
}

@Composable
private fun ArchiveField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, style = LocalDlcTextStyles.current.caption)
        Text(value, style = LocalDlcTextStyles.current.body)
    }
}

@Composable
private fun TurnButton(description: String, angle: Float, onClick: () -> Unit) {
    DlcPlainTooltipBox(description) {
        DlcButton(
            onClick = onClick,
            modifier = Modifier.size(42.dp, 32.dp).semantics { contentDescription = description },
            contentPadding = PaddingValues(0.dp),
        ) {
            ChevronIcon(Modifier.size(16.dp).rotate(angle), DlcColors.Text)
        }
    }
}
