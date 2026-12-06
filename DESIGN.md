---
name: ForceBreak — 夜墨护眼 (Nocturne Ink Wash)
description: 深夜墨韵暗色水墨桌面护眼守护系统，以冷月寒江、山岚流雾、朱砂印章与水波荡漾仪式感构建低眩光休息提醒体验。
colors:
  primary: "#C04231"
  primary-hover: "#D44E3B"
  primary-deep: "#9E3324"
  secondary: "#5B8783"
  warning-amber: "#D98C4A"
  ink-abyss: "#0E1318"
  ink-paper: "#151C24"
  ink-wash: "#1D2630"
  ink-hairline: "#2A3642"
  ink-focus: "#6E8C96"
  parchment: "#EAE4D7"
  mist-text: "#9CA8B2"
  smoke-text: "#A3B0BA"
  moon-glow: "#D8D2C5"
typography:
  display:
    fontFamily: "KaiTi, FangSong, SimSun, serif"
    fontSize: "46px"
    fontWeight: 400
    lineHeight: 1.35
    letterSpacing: "0.02em"
  headline:
    fontFamily: "Georgia, Palatino Linotype, Noto Sans SC, serif"
    fontSize: "42px"
    fontWeight: 700
    lineHeight: 1.1
    letterSpacing: "0.01em"
  title:
    fontFamily: "Noto Sans SC, Microsoft YaHei UI, Microsoft YaHei, sans-serif"
    fontSize: "14.5px"
    fontWeight: 700
    lineHeight: 1.4
    letterSpacing: "0em"
  body:
    fontFamily: "Noto Sans SC, Microsoft YaHei UI, Microsoft YaHei, sans-serif"
    fontSize: "13px"
    fontWeight: 400
    lineHeight: 1.5
    letterSpacing: "0em"
  label:
    fontFamily: "Noto Sans SC, Microsoft YaHei UI, Microsoft YaHei, sans-serif"
    fontSize: "12px"
    fontWeight: 400
    lineHeight: 1.4
    letterSpacing: "0em"
rounded:
  xs: "3px"
  sm: "5px"
  md: "7px"
  lg: "10px"
  xl: "12px"
spacing:
  xs: "4px"
  sm: "10px"
  md: "16px"
  lg: "20px"
  xl: "28px"
components:
  button-cinnabar:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.parchment}"
    typography: "{typography.title}"
    rounded: "{rounded.md}"
    padding: "10px 24px"
    height: "42px"
  button-cinnabar-hover:
    backgroundColor: "{colors.primary-hover}"
  button-secondary:
    backgroundColor: "{colors.ink-wash}"
    textColor: "{colors.parchment}"
    typography: "{typography.body}"
    rounded: "{rounded.md}"
    padding: "7px 14px"
  seal-unlock:
    backgroundColor: "{colors.primary}"
    textColor: "{colors.parchment}"
    rounded: "{rounded.sm}"
    size: "48px"
  card-settings:
    backgroundColor: "{colors.ink-paper}"
    rounded: "{rounded.lg}"
    padding: "20px"
  input-ink:
    backgroundColor: "{colors.ink-wash}"
    textColor: "{colors.parchment}"
    typography: "{typography.body}"
    rounded: "{rounded.md}"
    padding: "8px 11px"
---

# Design System: ForceBreak — 夜墨护眼 (Nocturne Ink Wash)

## Overview

**Creative North Star: "夜泊寒江 · 朱砂启幕"**

ForceBreak 的视觉系统以深夜书房中的宋代水墨画卷为蓝本，在深墨青宣纸底色上克制地调度冷月、山岚、松枝与朱砂印章。整体设计专为夜间与长时间伏案场景打造，彻底放弃刺眼高光白底与廉价默认系统控件，让“倒计时—轻柔预警—全屏入静—踏波解锁”形成一套安静且有仪式感的护眼节律。

**Key Characteristics:**
- 深墨青三层阶梯背景（`#0E1318` → `#151C24` → `#1D2630`），在暗环境下保持文字 AA 级清晰对比同时杜绝眩光。
- 朱砂印章红（`#C04231`）只承担唯一主操作与解锁印信，青瓷色（`#5B8783`）标示专注进度与激活态。
- 动态部分运行在半分辨率离线预烘焙画布之上，兼顾 JavaFX `SWPipeline` 软件渲染的绝对稳定性与 `1ms` 级帧耗时。

## Colors

以深夜水墨沉静色调为主体，辅以克制的青瓷进度色与朱砂印章焦点色。

### Primary
- **朱砂印章红 (Cinnabar Seal)** (`#C04231`, 悬停 `#D44E3B`, 按下 `#9E3324`): 主窗口底部唯一提交动作「保存并重新计时」、预警弹窗核心延时操作边框以及全屏锁屏右上角「解」字印章。

### Secondary
- **青瓷墨玉 (Celadon)** (`#5B8783`): 顶部计时钟表专注圆环、锁屏方式分段控件激活态边框、开机自启勾选框以及预警弹窗倒计时进度线。
- **暖灯琥珀 (Amber Warning)** (`#D98C4A`): 最后 60 秒专注临近结束的计时弧与 30 秒预警弹窗右侧等宽数字倒计时。

### Neutral
- **深墨渊底 (Ink Abyss)** (`#0E1318`): 主控制面板外框及标题栏底色、全屏夜墨画卷底层。
- **夜墨宣纸 (Ink Paper)** (`#151C24`): 设置表单卡片面板及右下角预警弹窗底色。
- **淡墨洗 (Ink Wash)** (`#1D2630`): 文本输入框、次要按钮及幽灵按钮常态填充。
- **墨骨细线 (Ink Hairline)** (`#2A3642` / 聚焦 `#6E8C96`): 1px 结构描边与焦点态边框。
- **宣纸米白 (Parchment)** (`#EAE4D7`): 主倒计时、输入框正文、全屏楷体寄语与月白波光。
- **山岚灰蓝 (Mist & Smoke Text)** (`#9CA8B2` / `#A3B0BA`): 表单字段标签、辅助说明及文件名回显。

### Named Rules
**The Cinnabar Seal Rule.** 朱砂红在任意界面中严格控制占比（≤10%），仅用于“重新立约（保存计时）”与“破幕解印（解锁）”两类高权重仪式节点，不在装饰线条或普通标签中滥用。

## Typography

**Display Font:** `KaiTi` (回退 `FangSong`, `SimSun`, `serif`)
**Headline / Numerals Font:** `Georgia` (回退 `Palatino Linotype`, `Noto Sans SC`, `serif`)
**Body / UI Font:** `Noto Sans SC` (回退 `Microsoft YaHei UI`, `Microsoft YaHei`, `sans-serif`)

**Character:** 楷体负责诗意寄语、品牌副题与方印篆文（「息」「解」），Georgia 衬线数字承担钟表与秒数倒计时的清晰读取，思源黑体保证 Windows 桌面设置表单的可扫描性与行高均衡。

### Hierarchy
- **Display** (`400`, `46px`, `1.35`): 全屏锁屏中央居中留白寄语，配合深墨柔和投影保持可读性。
- **Headline** (`700`, `42px`, `1.1`): 主面板顶部圆形水墨表盘内的剩余专注时间。
- **Title** (`700`, `14.5px`, `1.4`): 预警弹窗标题「即将入静歇息」与主行动按钮文字。
- **Body** (`400`, `13px`, `1.5`): 设置面板标签、输入框文本与选项文字。
- **Label** (`400`, `12px`, `1.4`): 提示副文案、分钟单位及文件截断名称。

## Layout

主控制面板采用紧凑的 `460×632` 无边框定宽窗口，自上而下依次为：`42px` 可拖拽暗色标题栏 → `186px` 动态水墨表盘视觉中心 → 单层圆角设置表单面板（5 行两列精准对齐，左右 `22px` 安全留白）→ 底部通栏朱砂 CTA。右下角预警弹窗固定 `316×148` 卡片包裹在 `34px` 透明阴影缓冲内，贴近任务栏上方 `20px` 边距静默呈现。全屏锁屏采用 `Screen.getScreens()` 逐屏无边框覆盖，中央保留大面积留白（≥50% 视野），避免压迫感。

## Elevation & Depth

界面整体采用**深墨色调分层（Tonal Layering）**而非厚重投影堆叠：主面板内部表单通过 `#0E1318` 与 `#151C24` 的明度差以及 `1px` `#232E38` 细线区分层级；仅悬浮于桌面之上的右下角预警弹窗使用独立阴影底板（`DropShadow radius: 22, offsetY: 8, color: rgba(4,7,10,0.72)`），与文本渲染层物理隔离以避免 `SWPipeline` 字体边缘发虚。

## Shapes

- 方印印章采用微倒角方形（`3px`–`5px` 圆角）并内嵌 `1px` 半透明宣纸内框线，还原实体石印雕刻质感。
- 常规输入框、分段开关与按钮统一 `7px`–`8px` 圆角；弹窗浮层使用 `12px` 圆角并配以等圆角裁剪层。
- 禁止使用零模糊硬偏移阴影或尖锐多边形几何剪切充当自然物象。

## Components

### 朱砂方印按钮 (Cinnabar Primary & Unlock Seal)
- **Shape:** 通栏主按钮 `8px` 圆角，全屏右上角「解」印章为 `48×48` 方形 `5px` 圆角。
- **Primary:** `#C04231` 填充配 `#F7F1E5` 文字及 `1px` `#D66857` 轻亮边，主按钮高度 `42px`。
- **Hover / Focus:** 悬停平滑提亮至 `#D44E3B`，全屏「解」印章仅由外围透明子光环框响应，按钮本体保持静止不抖动。

### 分段模式切换器 (Segmented Mode Toggle)
- **Style:** `#10161D` 深槽底色与 `#24303B` 边框包裹「纯动态水墨山水」与「自定义配图」双等宽按钮。
- **State:** 选中项亮起 `#1F3137` 青瓷底色与 `1px` `#5B8783` 边框。

### 预警浮层卡片 (Nocturne Warning Card)
- **Corner Style:** `12px` 圆角，外周预留 `34px` 阴影缓冲避免投影裁切。
- **Background:** 独立 `shadowPlate` 配合内部预烘焙羽化云雾与渐隐远山，底部嵌入 `2.5px` 青瓷→琥珀倒计时进度细线。

### 动态水墨画布 (InkWashCanvas)
- **Architecture:** 静态夜空冷月、四重晕染远山（无矢量硬描边）、松枝簇群笔触及 `MODE_IMAGE` 边缘墨晕离线烘焙为单张 `WritableImage`；动态飘移山岚、断裂水月波光及点击/解锁七重羽化水波运行于半分辨率 `Canvas`（`SWPipeline` 下实测 `< 1ms/frame`）。

## Do's and Don'ts

### Do:
- **Do** 在 `SWPipeline` 下保持静态画卷离线单次烘焙、动态水雾与水波在半分辨率画布渲染，并在窗口隐藏时立即停止 `AnimationTimer`。
- **Do** 将阴影特效单独施加在无子文本节点的背景底板上，保证中文小字在软件渲染下边缘锐利。
- **Do** 使用径向渐变羽化精灵或宽幅多层渐隐笔触表现云雾与水波，保留自然氤氲感。

### Don't:
- **Don't** 在非透明背景的独立无边框弹窗中使用未配置常态样式的默认 `.button`（会导致系统亮灰按钮穿帮）。
- **Don't** 在山脊或水面涟漪中使用高反差 `1px` 矢量轮廓线或对称射线状星芒替代水墨笔触。
- **Don't** 在主操作面板擅自添加与核心计时设置无关的额外按钮或卡片嵌套。
