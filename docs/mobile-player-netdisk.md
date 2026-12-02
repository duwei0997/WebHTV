# 手机版播放信息与网盘入口

## Recovery anchor
- 目标：手机版 applicationId 与 TV 一致；点播/直播菜单联动两行音视频信息，标题 16→18sp、信息 16sp；上下背景距音频文字底边/进度条上边 50px，28dp 镜像圆角；首页下载与菜单之间新增网盘图标，增强设置网络存储进入同页。
- 用户已确认实施，允许 GitHub 云编译与本机安装，仅要求完整性与启动运行验证，交互视觉由用户验收。
- 基线 main / 25b1e7a08075e662687b35bded68d3941927b49c。
- Git 元数据缺失；bundle 克隆因缺少父提交失败，改由 GitHub 同锚点 shallow clone 取得元数据，源码保持不覆盖。
- 保护 README.md 与归档缺失的 .codex tracked 文件；app/.cxx 与其他构建残留不碰。忽略归档文件模式差异（仓库本地 core.fileMode=false）。
- 范围 app/src/mobile、.github/workflows/build-mobile.yml、本文件。不改 TV、公共播放器或依赖。
- task guard 使用 /tmp/webhtv-mobile-remote/.codex/scripts/task_guard.sh（工作区该脚本归档缺失，保持原状）。
- 实现已落地：MobileControlBackground 按音频末行底边+50px、TimeBar 顶边-50px 绘制；点播/直播 showControl 与 setSizeText 填充两行信息；标题18sp、信息16sp；手机 DriveActivity/DriveAdapter/布局；首页和增强设置共用入口；单独 mobile ARM64 workflow。
- 静态验证：/tmp/verify_webhtv_mobile.py 通过（XML、原控制ID保留、字号、入口与Manifest、资源可达、diff whitespace）。脚本初次将原有依赖的 exo_icon_previous 误判本地缺失，修正为仅校验新增资源后通过；Java 编译待 CI。
- 本机 ADB 无设备，127.0.0.1:5555 拒绝连接；已请用户开启无线调试并提供连接/配对信息。未卸载或清数据。
- 下一步：提交到 main，触发 build-mobile.yml，下载后核验 APK；待本机 ADB 就绪安装启动。

## 设计依据与取舍
本次是已确认 TV 设计的手机适配，不涉及播放器内核、依赖和网络协议变更，采用局部移植而非新架构。
- app/build.gradle defaultConfig 已是 com.yg.webtv1，mobile 无覆盖：沿用即可，不更改 namespace / Java package。
- 手机 view_control_vod/live.xml 已有 title(16sp)、size(11sp)、seek；标题包含剧名与集名。保留已有点击操作，增加第二行 audioInfo；视频与音频不受独立 OSD 开关影响，整个 control 根随菜单显隐。
- main/ui/custom/PlayerOsdController#getInfoLines 提供 TV 同款真实视频/音频信息，复用并在现有 setSizeText 事件及 showControl 更新，避免新建后台轮询或虚构数据。
- main/setting/PlayerSetting#applyControlAlpha 对手机会给整个控制根铺黑，不能直接沿用。新增手机专属 Drawable，仅在顶部/底部区域绘制；依据子视图实际坐标计算 50px，不换算成 dp，也不靠整层 alpha 影响文字。28dp 圆角参考 TV。drawable 随根视图销毁，无定时任务或外部引用。
- 不变方案无法满足信息与局部背景；原样复制 TV 会引入 leanback 控件与遥控器 API；选择 mobile 专属布局、RecyclerView 网盘页，共享现有 netdisk 数据/加密/代理能力。
- 手机网盘页功能与 TV 同步（账号、添加/编辑/删除、浏览、播放、返回上级），触摸列表与导航栏适配。异步目录请求捕获账号/路径、代次与生命周期，避免返回/切换后旧回调串页。
- 证据为本次读取的上述本地实现与 TV DriveActivity/DriveAdapter；未引入新平台 API/协议，外部论文、上游提交、基准、依赖研究与本次已定 UI 移植无关。

## 验收与回滚
- 云编译只构建 mobile arm64 debug，TV workflow 保持不动。
- APK ZIP/CRC、dex、manifest、arm64 native libs 与包名核对；本机覆盖安装后启动 HomeActivity，网盘页与播放页仅做基本启动检查，有完整 crash 日志才下结论。
- 不卸载本机已有应用或清用户数据。安装权限/ADB 连接未具备时如实记录。
- 回滚为 revert 本任务提交；无存储 schema 变动。
