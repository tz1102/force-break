# Product

<!-- impeccable:product-schema 1 -->

## Platform

adaptive

## Users

长时间伏案在 Windows 桌面工作或交易的个人开发者与桌面重度用户，需要不被轻易忽略但又不刺眼的定时强制休息提醒。

## Product Purpose

通过系统托盘静默倒计时、临近锁屏前的轻柔提示弹窗，以及到期后的全屏覆盖遮罩，强制使用者暂时离开屏幕，保护颈椎与视力。

## Positioning

轻量级本地免安装 Windows JavaFX 桌面休息守护工具：支持多显示器同步遮罩、动态托盘分钟/秒级数字重绘、Windows 开机自启注册表写入，以及纯动态夜墨山水与自定义配图双模式锁屏。

## Operating Context

- 运行环境：Windows 10/11 桌面环境（支持单屏与多屏 / 虚拟扩展屏），使用 `jpackage` 打包为独立免安装 `ForceBreak.exe` 运行目录。
- 图形管线：固定启用 JavaFX 软件渲染（`-Dprism.order=sw`）以规避 D3D9Ex 在后台潜伏、切屏或虚拟显示驱动下出现的画面未刷新穿透问题。
- 持久化：本地配置保存在 `~/.forcebreak/config.properties`（`workMinutes`、`message`、`imagePath`、`lockMode`）。

## Capabilities and Constraints

- 核心功能边界：专注时长设置（分钟）、锁屏模式切换（纯动态水墨山水 / 自定义配图）、锁屏文案与本地图片选择、Windows 开机自启开关、保存并重新计时；不增加多余控制项。
- 30 秒前预警弹窗：右下角静默弹出且不抢夺当前前台窗口焦点，支持「延时 15 分钟」与「忽略」。
- 锁屏覆盖：全屏覆盖所有显示器并保持置顶，仅通过右上角解锁按钮解锁并重新开始下一轮专注计时；禁用 `Alt+F4` 与最小化绕过。

## Brand Commitments

- 视觉世界由用户明确指定为「深夜墨韵暗色水墨」（深墨青底、月色云烟、朱砂印章），夜间护眼不刺眼。
- 解锁交互明确指定为点击右上角朱砂印章触发「水波荡漾」扩散消散效果。
- 锁屏全屏呈现动态水墨画，预警弹窗具备顺滑动画，主面板保留完整现有功能与简洁结构。

## Evidence on Hand

- 源码入口：`src/main/java/com/tz1102/forcebreak/Launcher.java`、`App.java`、`WarningPopup.java`、`LockScreenStage.java`、`LockScreenManager.java`、`ConfigManager.java`、`CountdownManager.java`、`AutoStartUtil.java`
- 构建脚本与图标：`pom.xml`、`build.bat`、`src/main/resources/icon.ico`

## Product Principles

1. **护眼克制**：夜间高对比、低眩光，避免刺眼纯白背景与高频闪烁。
2. **明确可控**：专注计时、倒计时状态、模式切换与延迟操作一目了然，不抢夺正常打字输入焦点。
3. **动静有度**：水墨云烟与水波涟漪服务于“入静”与“解脱”的仪式感，窗口隐藏时零空转开销。
