# 映渡 · XT Link

用 Android 手机连接富士 X-T3，浏览、挑选和导入照片与视频。映渡支持快速传图、照片工坊、前台同步和无线监视器。连接相机、传图和修图无需注册或激活，照片在本机处理。

**[直接下载映渡 2.1 APK](https://github.com/brandonRong/XTLink/releases/download/v2.1/XTLink-2.1.apk)** · [发布说明](https://github.com/brandonRong/XTLink/releases/tag/v2.1) · [SHA-256 校验文件](https://github.com/brandonRong/XTLink/releases/download/v2.1/SHA256SUMS.txt)

Android 10 及以上可安装。2.1 新增 GitCode 日志反馈，原有的相机功能可继续使用 [2.0 离线试机指南](docs/XTLink-2.0-guide.html)。从文件页下载 HTML 后用浏览器打开，试机记录保留在本机。

[GitCode 项目](https://gitcode.com/brandonRong/XTLink) · [GitHub 项目](https://github.com/brandonRong/XTLink) · **[GitCode 问题反馈](https://gitcode.com/brandonRong/XTLink/issues)** · [GitHub 日志反馈](https://github.com/brandonRong/XTLink/issues?q=is%3Aissue%20in%3Atitle%20XTLog)

<img src="docs/home.png" alt="映渡的连接首页" width="245"> <img src="docs/studio.png" alt="照片工坊，胶片相框与 EXIF 水印" width="245"> <img src="docs/monitor.png" alt="无线监视器，模拟画面与遥控参数" width="245">

*图为 Android 15 测试环境渲染，取景画面、拍摄参数、文件名和日期均为模拟数据。尚未与实体 X-T3 和一加 13 联合测试。相机提供哪些功能取决于固件、拍摄模式和连接方式。*

| 想做的事 | 入口 | 结果 |
| --- | --- | --- |
| 先试修图 | 首页 → 照片工坊 | 选手机 JPEG，批量导出新副本 |
| 快速挑片 | 连接后 → 胶卷 | 先看首屏，按日期、格式、保存状态或卡槽挑选 |
| 接收新照片 | 拍摄与同步 → 拍完自动传 | 只在前台核对和接收新增 JPEG |
| 遥控拍摄 | 拍摄与同步 → 无线监视器 | 无线取景、对焦、单张快门、可用的曝光调节 |
| 检查连接慢在哪 | 胶卷 → 工具 → 连接耗时 | 查看最近一次连接的分段耗时 |
| 反馈故障 | 首页 → 日志反馈 | 写一句现象，优先用 GitCode，GitHub 可选 |

同一签名的旧版可直接覆盖安装。保留原有配对与传图记录，使用中请勿卸载旧版或清除应用数据。

首页真机照片 [《X-T3-3.jpg》](https://commons.wikimedia.org/wiki/File:X-T3-3.jpg) 由 Raphaell77 拍摄，采用 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) 许可。安装包内置 [Wikimedia Commons 的 1280 像素缩放版](https://thumb.wikimedia.org/wikipedia/commons/thumb/d/df/X-T3-3.jpg/1280px-X-T3-3.jpg)，应用在显示时添加圆角和底部渐变。照片及预览中的照片改编沿用相同许可。可在「使用帮助 → 照片来源」查看署名和原作。

## 第一次连接

1. 在手机打开蓝牙和 Wi-Fi，退出其他正在连接相机的应用。相机开机，进入[连接设定](https://fujifilm-dsc.com/zhs/manual/x-t3/menu_setup/connection_setting/index.html)，选择「蓝牙/智能手机设置 → 配对注册」。
2. 在映渡点「首次配对 → 开始查找」，选择自己的 X-T3。在机身上确认 XT Link，再同意手机加入相机热点。Android 13 及以上需允许附近设备，Android 10 到 12L 的无线搜索需要开启定位并授权精确位置。映渡不记录位置。
3. 再次使用时，保持相机开机、蓝牙开启、当前配对目标为 XT Link。打开映渡后会尝试重连。可在「配对管理」中关闭重连或忘记相机。手机系统可能再次询问入网许可。相机休眠时半按快门，[X-T3 不支持完全关机时连接相册](https://digitalcamera-support-en.fujifilm.com/digitalcameraengpcdetail?aid=000004150)。
4. 轻触或横向拖动选图，点「保存」导入 `Pictures/XTLink`。需要全尺寸 JPEG 时请在机身上关闭手机图像缩放。相机提供的格式和像素由固件与设置决定。

## 快速传图

<img src="docs/detail.png" alt="JPEG 大图预览" width="315"> <img src="docs/filters.png" alt="按文件格式、日期和保存状态筛选" width="300">

- **先看首屏。** 胶卷优先加载当前屏幕的缩略图。重连时核对相机和目录特征，优先复用本机目录索引与缩略图。标有「缓存 · 核对中」的照片暂时不能选取。默认优先读取相机目录中较新的编号。需要严格按时间排列时，点「工具 → 按拍摄时间从新到旧」，等待核对整张卡。选择「首页」或按系统返回键可保留连接、选图和浏览位置 60 秒。「断开」会立即结束连接。
- **批量挑图。** 点「筛选」选择日期、JPEG、RAF、视频或只看未保存。读卡器使用文件修改日期。点「选未存」选中当前范围内能可靠识别、尚未保存的照片。已有选图会保留，保存前点「已选」可跨筛选核对。需要时才读取完整目录，读取中可以取消。照片很多的无线目录可能需要等待。
- **网格操作。** 先横滑再上下拖动可连续选取或取消一段照片。竖向滑动浏览。点列数可在 3、5、7 列间切换，窄屏最多 5 列。密集视图显示文件编号，RAF 额外标记 R。
- **先看大图。** 长按 JPEG 后点「看大图」，支持双击或双指缩放、拖动，显示可用的拍摄参数。预览按内存预算缩放。点「保存这张」只导入当前文件，其他选图会保留。最近查看的一张相机 JPEG 在当前连接内可直接复用，保存时保留相机提供的完整字节。已保存的照片优先从本机相册读取。RAF 只使用来源提供的缩略图。
- **中断后继续。** 开始批量保存时记下可识别的待传文件。下次通过同一方式打开同一来源，点「核对并续传」，可先看匹配结果再继续。已导入的照片会跳过，未完成的单个文件从头读取。日期缺失或无法唯一识别的文件请手动选取。尚未点保存的选图在断开后不保留。
- **核对像素。** 保存单张 JPEG 后显示文件的实际像素。收到的长边和短边均小于目录标注时，会提示检查机身的「调手机图尺寸」。目录未提供尺寸时无法自动判断是否缩小。

## 导入视频和双卡照片

- 选择 MOV 或 MP4 文件后点保存。视频直接写入 `Movies/XTLink`，保留原始编码。导入时检查文件长度和主要容器区段，无法由此判断每一帧是否可播放。若传输中断，未完成的文件会从相册中移除，能识别的待传项会保留。
- USB 连接下，若相机提供多个存储区，可在「筛选」中按卡选择。卡号按设备提供的次序显示。USB 优先流式读取，部分设备会改用分块读取。
- Wi-Fi 模式只有在机身报告当前回放卡时才提供切卡入口。工具中选择目标卡槽后会向相机核实结果。切换会清空当前未保存的选图，不改变拍摄写入卡槽。没有此入口时，在机身回放时长按回放键选择卡，再连接。用读卡器时请分别选择对应卡的 DCIM。
- X-T3 的无线接口为 2.4 GHz。无线传输只处理机身实际开放的文件，不能保证无线 RAF 或视频。大文件、RAF、尤其接近或超过 4 GiB 的视频优先使用读卡器。[相机规格](https://fujifilm-dsc.com/zhs/manual/x-t3/technical_notes/spec/index.html) · [富士无线兼容表](https://digitalcamera-support-en.fujifilm.com/digitalcameraengpcdetail?aid=000004150)

## 照片工坊

1. 首页点「照片工坊」从手机选 1 到 100 张 JPEG，也可以在胶卷选图后用「工具 → 保存后进入照片工坊」。仅 JPEG 能进入工坊。
2. 可选无框、白框、黑框、胶片和留白。EXIF 水印使用照片里现有的机型、拍摄参数和可选日期。点「签名与尺寸」修改署名和导出尺寸。按住预览查看原图。
3. 选择原色、暖阳、青岚、银盐、柔雾，或用「导入 LUT」打开适合 sRGB 照片的 2 到 65 阶标准三维 `.cube` 文件。自定义 LUT 只供本次工坊使用。用强度条比较效果。内置调色为本项目自制。
4. 统一设置后逐张导出到 `Pictures/XTLink/Studio`，生成质量 96 的 sRGB JPEG。长边上限为 6240、3840 或 2048 像素，相框额外计算。小图不放大，内存受限时会降低尺寸并在结果中提示。副本不复制原 EXIF、GPS 等附加数据。原文件保持不变。停止批量处理时，已完成的副本保留。

## 拍摄与同步（实机待验证）

<img src="docs/watch.png" alt="前台接收新 JPEG 的模拟界面" width="200"> <img src="docs/monitor-land.png" alt="横屏无线监视器模拟界面" width="530">

首页点「拍摄与同步」，或者连接后点胶卷的「工具」。进入取景或同步前请先保存当前选图。切到后台会停止取景或自动接收。

- **拍完自动传。** 出现「已准备好，可以拍摄了」后再拍。前台约每 4 秒检查新 JPEG，也可点「立即检查」。先核对原有照片，已保存项会跳过。若旧照片无法匹配、顺序明显改变或卡槽变化，应用会暂停，需重新核对胶卷。若机身在浏览模式锁住快门，可改用监视器的拍后导入。
- **机身精选。** 按 1 到 5 星阈值或保护标记筛选。读取星级时每个 JPEG 或 RAF 最多读取前 160 KiB。未提供标记、文件头无可识别星级或评分未写入文件的照片可能无法筛出。扫描可以取消。
- **机身发送队列。** 在相机[回放菜单](https://fujifilm-dsc.com/zhs/manual/x-t3/playback/menu_playback/index.html)选择发送照片。若连接时机身明确报告发送状态，应用会在接收前询问一次，只接收机身逐项提供的 JPEG。持续重复同一项会暂停。未识别队列时请从胶卷手动挑选。
- **无线监视器。** 使用静态单张、AF-S。出现活动画面后，轻触画面请求对焦，方框显示估算位置，不能证明合焦。可切换网格或解锁对焦。快门、光圈和曝光补偿可逐步调整。ISO 只在机身明确提供可写档位时出现。调节会影响机身后续拍摄，请记下原值。没有画面时可尝试机身「无线通信」与手动连接。
- **遥控快门。** 只有点「拍照」才发送单张快门。连接异常时不会自动重发，请先在机身回放确认。勾选「拍后导入 JPEG 并返回胶卷」会在拍摄后退出取景，查找自进入监视器以来的新 JPEG。若相机写卡较慢，可稍后点「工具 → 刷新胶卷」。

## 本机记录与清理

映渡从 1.4 起记录本应用导入的照片。旧版导入、其他应用保存或更换连接方式的照片可能再次出现。记录使用来源、文件名、时间、格式及可用的存储卡、文件尺寸等元数据生成摘要，并关联本机相册条目和文件长度。连接时会核对已保存文件是否仍在相册。更换存储卡、重设机身时钟或更改照片时，请核对选图，元数据相同的文件仍有可能混淆。

1.4 的主要来源记录沿用旧标识。2.0 将无线第二卡槽单独区分，旧版在该卡上的已保存标记可能需要重新核对。目录索引只保存校验摘要，清理缩略图时同步清理。缩略图只放在应用私有缓存中，预算为 64 MiB、最多 2,048 张。大图预览最多保留最近一张临时 JPEG，切换大图、保存或结束连接时清理，异常退出的残留会在下次启动清理。首页「传图管理」可分别清除缩略图、待续传任务和已保存标记。不会删除手机相册和存储卡中的照片。这些记录和图片不会加入日志反馈。

## 连接不顺时

- 首页「传图管理 → 最近连接耗时」或胶卷「工具 → 连接耗时」可以查看蓝牙、入网、相机握手、目录就绪和第一张缩略图等阶段。耗时包括等待机身和系统确认的时间。暂停日志将同时暂停计时。
- 相机热点无需接入互联网。请保留此连接。相机通信使用对应 Wi-Fi 网络，其他应用可以继续使用手机流量。传输期间请保持映渡在前台。
- 无法通过蓝牙连接时，使用相机[回放菜单](https://fujifilm-dsc.com/zhs/manual/x-t3/playback/menu_playback/index.html)的「无线通信」，在映渡选择「手动连接 X-T3」。
- 使用数据线时，将机身连接模式设为 USB 读卡器，关机、接入 OTG 数据线、再开机。支持 PTP 的设备可用「USB 直连」。挂载为磁盘的相机或 SD 卡用「读卡器导入」选择 DCIM。RAF 建议用读卡器。

## 反馈问题

1. 在首页点「日志反馈」，写一句遇到的现象，例如「连接后看不到缩略图」。
2. 点绿色的「前往 GitCode 提交」。网页会预填带 `[XTLog]` 的标题和下方诊断日志。登录所选网站，核对后点提交。若登录时页面丢失草稿，返回映渡再点一次即可。
3. 如果 GitCode 打不开，返回映渡点「前往 GitHub 提交」。两个平台的反馈独立保存，选一个提交即可。若网页提示超时，先在所选项目里查看是否已提交，避免重复。

<img src="docs/feedback.png" alt="映渡 2.1 日志反馈，GitCode 为主要入口，GitHub 为备选" width="295">

在 [GitCode Issues](https://gitcode.com/brandonRong/XTLink/issues) 搜索 `XTLog`，或查看 [GitHub 待处理反馈](https://github.com/brandonRong/XTLink/issues?q=is%3Aissue%20is%3Aopen%20in%3Atitle%20XTLog)。不带日志也可直接[在 GitCode 新建问题](https://gitcode.com/brandonRong/XTLink/issues/create)或[在 GitHub 新建问题](https://github.com/brandonRong/XTLink/issues/new)。

- 本地默认保留最近 32 条事件，可暂停或清空。只记录版本、Android API、步骤、相对毫秒数、必要的状态码及应用内错误位置。诊断日志不记录照片内容、文件名、地址、序列号、配对凭据或系统日志。
- 点击平台按钮时，输入的问题和预览中的日志将通过链接传给所选网站，可能出现在浏览记录里。**提交后内容公开，关联提交者的平台账号。** 请不要输入真实姓名、联系方式、配对码或其他隐私信息。应用没有内置仓库令牌，不会在后台上传或自动转发到另一平台。
- 没有网络时可复制或导出 TXT。预览、复制、导出与预填的日志段相同。链接过长时只保留最近的完整记录。清空本机日志不会删除已导出或已公开的内容。

### 如何读日志

每次打开应用、配对或重新发起连接时从 0 毫秒计时。定位到最近一次尝试，按行看最后一个成功步骤和首个异常。

| 事件 | 排查方向 |
| --- | --- |
| `DENIED`、`BT_OFF`、`WIFI_OFF` | 手机权限、蓝牙或 Wi-Fi 开关 |
| `SCAN`、`FOUND`、`GATT`、`SERVICES` | 机身是否在配对画面，连接和服务发现的系统状态码 |
| `CHECK_BODY`、`REGISTER`、`START_AP` | 机身匹配、注册确认或启动热点 |
| `WIFI_JOIN`、`IP_WAIT`、`IP_TIMEOUT` | 系统加入热点后是否取得相机网段的地址 |
| `CONNECTED`、`OPEN_CAMERA`、`LIST`、`ALBUM` | 网络、相机协议握手、目录、相册就绪 |
| `THUMB_FAIL`、`CACHE_HIT`、`PREVIEW_FAIL` | 缩略图、首次缓存命中、大图预览 |
| `CATALOG`、`CATALOG_STOP`、`CATALOG_FAIL` | 整卡信息核对、取消或部分读取失败 |
| `RESUME`、`SAVE_FAIL`、`SAVE_OK`、`HISTORY_FAIL` | 恢复选图、原文件传输、写入相册及本机记录 |
| `PARK`、`RETURN`、`IDLE_CLOSE`、`SMALL_IMAGE` | 暂回首页、返回胶卷、超时断开、收到的 JPEG 尺寸偏小 |
| `FIRST_TILE`、`INDEX_HIT`、`INDEX_FAIL` | 首张缩略图、目录缓存命中或失效 |
| `SLOT_FAIL`、`RATING_FAIL`、`SYNC_FAIL` | 回放卡槽、文件头星级与新片接收 |
| `LIVE`、`LIVE_FRAME`、`LIVE_FAIL`、`REMOTE_FAIL` | 开始取景、首帧、取景异常与遥控错误 |
| `AF`、`STEP`、`SHUTTER` | 对焦、曝光参数和快门请求得到确认，实际结果以机身为准 |
| `EDIT_FAIL` | 输入照片、LUT 或副本导出问题 |
| `CRASH` | 可捕获的 Java 未处理异常类型和代码行。系统强杀、原生崩溃和内存耗尽可能没有记录 |

例如 `SLOT_FAIL PTP1016.D244/201D` 表示机身拒绝了回放卡槽设置。`REMOTE_FAIL PTP100E/EOF` 表示发送快门后未收到完整结果，需先核对机身。不会记录文件编号、参数值或对焦坐标。

## Windows 构建与验证

使用 JDK 17 或更高版本、Python 3、PowerShell 7 和 Android SDK。设置 `JAVA_HOME`、`ANDROID_HOME`，安装 API 35 平台和 Build Tools 35.0.0。可用 `XT_BUILD_TOOLS` 指定其他兼容的构建工具路径。

```powershell
python -X utf8 build.py
./test.ps1
```

生成的 `build/aligned.apk` 尚未签名。需要安装时，把 `XT_KEY_DIR` 设为仓库外仅自己可读的持久目录，再执行 `python -X utf8 build.py sign`。第一次会在该目录创建本地签名材料，口令由当前 Windows 用户的 DPAPI 保护。签名文件和口令请单独保管，签名不同无法覆盖安装。签名包为 `build/XTLink-2.1.apk`，包名为 `cn.xtlink.camera`，版本号为 7。

Android 界面测试使用 Robolectric 4.14.1，测试脚本的 JVM 选项已在 JDK 25 上验证。首次准备依赖需访问 Maven Central 和 Android 的公开预构建仓库。使用 PowerShell 从工程根目录运行以下命令。

```powershell
Push-Location uitest
python deps.py
python androidxtest.py
pwsh -File ./smoke.ps1 -test All -app
if ($LASTEXITCODE) { throw 'Android tests failed' }
Pop-Location
```

Windows 上工程路径较长时，Robolectric 生成的测试数据库路径可能超出本机 SQLite 的限制。遇到 `SQLiteCantOpenDatabaseException` 时，可把环境变量 `XT_TEST_TMP` 指向较短、可写的专用临时目录后再运行界面测试。

单项测试可将 `All` 替换为 `GallerySmoke`、`FastWifiSmoke`、`StudioSmoke`、`FieldSmoke`、`StorageSmoke` 等类名。测试包含本地模拟相机、分块文件校验、Wi-Fi 和蜂窝网络并存、网络地址延迟、前台重连、图片字节一致性、缓存失效、换图保护、续传与反馈。蓝牙、入网授权和存储由模拟环境提供，测试不会发布 Issue。仍需真机确认初次配对、自动启动热点、不同固件、USB 兼容性及传输速度。

测试还覆盖本地模拟相机的三个通信通道、双卡、队列重复项、快门响应丢失、取景和拍后导入，及 USB 分块、MOV/MP4 中断处理、JPEG 全尺寸调色和导出。

在模拟的 240 张照片目录中，首屏读取了 15 张缩略图，核对全卡信息没有触发原图下载。重连测试中 15 张首屏缩略图均从缓存复用，核对前无法选图。另一项测试先预览 2048 × 1200 JPEG 再保存，模拟相机只传输一次原文件，落盘字节与来源一致。这些是请求数量与文件一致性检查，不能据此估算实际连接时间或传输速率。

## 协议资料

这是独立项目，与富士公司没有隶属关系。无线连接参考 [X-T3 5.11 配对服务](https://github.com/tiredboffin/fffw/blob/master/ffbt/cfg/xt3-0511.yaml)、[libfuji](https://github.com/petabyt/libfuji/blob/8b1f56bb28c822b76eb23ee168afd727be877904/src/fuji.c) 和 [公开的富士相机通信记录](https://github.com/maam00/fujikit/blob/main/docs/FUJIFILM-PROTOCOL.md)。部分启动热点指令依据其他机型的测试记录实现。取景和曝光调节参考 [公开的富士遥控指令记录](https://github.com/hkr/fuji-cam-wifi-tool/blob/master/lib/src/commands.cpp)，对焦区域按早期协议估算为 13 × 7，X-T3 实际坐标和各固件的响应仍待确认。评分字段参考 [ExifTool 富士标记说明](https://exiftool.sourceforge.net/TagNames/FujiFilm.html)。
