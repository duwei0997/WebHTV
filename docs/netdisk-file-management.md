# 网盘文件管理与浏览增强

## 范围

第一版针对 SMB、WebDAV、FTP 账号各自的账号 root 内相对路径，实现同账号文件与目录复制、剪切、粘贴、删除；不做跨账号/协议文件操作。界面包含长按、遥控器菜单键、全选、反选、多选、删除确认。支持图片预览、左右键切图、紧凑路径、多级返回焦点恢复与数字自然排序。

## 实现结构

- `netdisk/NetDiskClient.java`：增加默认 `copy/move/delete` 方法，避免破坏既有只读 fake 客户端。
- `NetDiskSession.openIndependent(account)`：创建与播放读缓存隔离、调用方关闭的专用客户端；浏览与文件操作在后台使用。`list(account, path)` 的 path 按账号根目录相对路径解释，空串列举账号 root；连接测试必须传空串，不能把已并入账号配置的 root 再传一次。
- `NetDiskFileOperations`：路径校验、批量预检查、同名冲突、父子目录重叠检测、逐项处理与部分结果。目录不能被复制到自身/子目录；不操作账号 root；失败剪切保留源。
- SMB：SMBJ 账号 root 内流式复制、`FILE_CREATE` 冲突保护、`rename(replace=false)`，拒绝重解析点；递归目录超限/异常时失败。
- WebDAV：带授权头的 `COPY/MOVE/DELETE`，复制深度 infinity、`Overwrite: F`；不接受 207 多状态作为完整成功，不跟随重定向执行写操作。
- FTP：同账号 root 解析；PASV/EPSV 先建立被动连接再列举或上传；严格解析目录条目，无法识别或超 8MiB 返回失败；支持 STOR/MKD/DELE/RMD/RNFR/RNTO。
- Leanback/Mobile `DriveActivity` + `DriveAdapter`：独立剪贴板绑定 accountId；焦点移动不勾选，激活条目才勾选；剪切只移除成功项；加载/操作请求带账号和 generation 校验；失败保留现有列表。
- `NetDiskImageActivity`：使用本机 `/netdisk` HTTP 代理及 Glide 按屏幕尺寸加载，DPAD 左右切图，返回退出。
- `NetDiskEntry`：目录优先、自然数字段比较，避免 `t10` 排在 `t2` 前。
- Leanback 路径最多两行、14sp、关闭字体内边距和额外行距；标题与添加按钮保持独立空间。完整路径可点击查看。

## 写入安全和边界

- 不覆盖同名目标：SMB、WebDAV 有服务器侧排他创建/Overwrite:F；FTP 先完整列目录并检查目标。标准 FTP 的检查与 STOR/RNTO 之间没有通用原子 no-replace primitive，服务端/外部客户端并发创建同名目标时仍存在竞态；FTP 复制/移动应由用户在单一客户端操作，若目标冲突会在预检查中报错。
- 目录复制若中途出错可能留下不完整目标目录；源保留，结果带失败项，用户可手动清理目标后重试。
- SMB 文件数上限、FTP 列表字节上限、FTP 服务端 LIST 格式差异可能使目录操作显式失败；不会把静默截断的内容当成完整目录继续删除。
- 删除目录递归执行。协议拒绝、断线或条目格式不完整时会报出失败；分层删除过程中断可能留下已删除子项与剩余内容并存的部分结果。

## 验证

- `NetDiskFileOperationsTest`：纯 Java 编译运行 PASS，覆盖批次预校验、同名冲突、目标保留、剪切部分成功/失败、删除部分结果、root 与子目录约束、目录优先和 `t1/t2/t10` 自然排序。
- Leanback 与 Mobile ARM64 flavor 的 Java 编译均 PASS，使用 `-x :chaquo:installArm64_v8aDebugPythonRequirements` 排除容器缺少的 Python 3.10 环境任务。此验证不包含完整 APK/native build。
- 8 个相关 XML/Manifest 文件解析 PASS；`git diff --check` PASS。
- `http://192.168.6.162/dav` 测试连接重复 `/dav` 已定位：测试入口重复传入 `draft.getRoot()`，现改为使用账号相对空路径；新增 NetDiskAddressTest 覆盖该地址解析/root 合并。纯 Java 解析/root 合并回归 harness PASS，UI 调用点静态断言 PASS。
- 修复后的 Leanback 与 Mobile `compile*JavaWithJavac` 任务均已成功；组合 Gradle 命令在资源处理阶段因 AAPT2 daemon startup failed 退出，所选 JUnit 测试任务未完成。这是资源工具启动失败，不能记为 JUnit PASS。
- 尚未连接真实 SMB/WebDAV/FTP 服务做远端写操作、构建新 APK、安装或实机视觉/遥控器验收。
- 本轮额外独立复跑上述两产品 Java 编译、纯 Java 测试、8 项 XML/Manifest 解析与 `git diff --check` 均 PASS。
- 文件管理与镜像代码已提交至本地提交 `f78ad3d4b550cb26cfd4ae8b10568c99951dbed1`，恢复 tag 为 `recovery/mirror-render-fix/20261215031924-f78ad3d4b550`。提交时使用仓库已经配置的 `/root/.cache/webhtv-write-objects` 作为临时 Git 对象写入目录；工作区 `.git/objects` 在普通写对象时留下 `.l2s.tmp_obj_*` 临时文件并报目标路径不存在。未改动仓库权限或属主。
- 首次提交闭环失败的旧记录已由本节事实更新：在设置 `GIT_OBJECT_DIRECTORY` 与已有 alternate 后，guard finish 最终成功；没有把 protected 的 README、mobile 文档或七项 `.codex` 删除加入该提交。

## 恢复锚点

Base: `57831cb71455f4312ada6fb6913c80fe9c4edf7b` (`main`)；当前功能提交 `f78ad3d4b550cb26cfd4ae8b10568c99951dbed1`。镜像功能仅保留 EXO，见 `mirror-render-fix.md`。保护改动仍留在工作区：`README.md`、`docs/mobile-player-netdisk.md` 和七项 `.codex` 删除。当前代码已提交并打本地恢复 tag；不推送、不安装或宣称设备验收通过。
