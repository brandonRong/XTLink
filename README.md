# 映渡 · XT Link

在 Android 手机上浏览富士 X-T3 的照片，把选中的文件保存到系统相册。支持蓝牙配对、Wi-Fi、USB 和读卡器。传图无需账号或激活码。

[查看全部日志反馈](https://github.com/brandonRong/XTLink/issues?q=is%3Aissue%20in%3Atitle%20XTLog) · [待处理反馈](https://github.com/brandonRong/XTLink/issues?q=is%3Aissue%20is%3Aopen%20in%3Atitle%20XTLog) · [新建问题](https://github.com/brandonRong/XTLink/issues/new)

<img src="docs/home.png" alt="映渡的连接首页" width="260"> <img src="docs/detail.png" alt="读卡器导入示例，JPEG 大图预览" width="260"> <img src="docs/filters.png" alt="按文件格式、日期和保存状态筛选" width="245">

*映渡 1.4 支持 Android 10 及以上。上图为 Android 15 模拟渲染，使用项目自带的相机实拍图测试预览，文件名和日期为测试数据。尚未完成 X-T3 与实体手机的联合测试。*

首页真机照片 [《X-T3-3.jpg》](https://commons.wikimedia.org/wiki/File:X-T3-3.jpg) 由 Raphaell77 拍摄，采用 [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) 许可。安装包内置 [Wikimedia Commons 的 1280 像素缩放版](https://thumb.wikimedia.org/wikipedia/commons/thumb/d/df/X-T3-3.jpg/1280px-X-T3-3.jpg)，应用在显示时添加圆角和底部渐变。照片及预览中的照片改编沿用相同许可。可在「使用帮助 → 照片来源」查看署名和原作。

## 第一次连接

1. 在手机打开蓝牙和 Wi-Fi，退出其他正在连接相机的应用。相机开机，进入[连接设定](https://fujifilm-dsc.com/zhs/manual/x-t3/menu_setup/connection_setting/index.html)，选择「蓝牙/智能手机设置 → 配对注册」。
2. 在映渡点「首次配对 → 开始查找」，选择自己的 X-T3。在机身上确认 XT Link，再同意手机加入相机热点。Android 13 及以上需允许附近设备，Android 10 到 12L 的无线搜索需要开启定位并授权精确位置。映渡不记录位置。
3. 再次使用时，保持相机开机、蓝牙开启、当前配对目标为 XT Link。打开映渡后会尝试重连。可在「配对管理」中关闭重连或忘记相机。手机系统可能再次询问入网许可。相机休眠时半按快门，[X-T3 不支持完全关机时连接相册](https://digitalcamera-support-en.fujifilm.com/digitalcameraengpcdetail?aid=000004150)。
4. 轻触或横向拖动选图，点「保存」导入 `Pictures/XTLink`。需要全尺寸 JPEG 时请在机身上关闭手机图像缩放。相机提供的格式和像素由固件与设置决定。

## 1.4 快速传图

- **先看首屏。** 胶卷优先加载当前屏幕的缩略图。再次连接时，先核对来源与照片信息，再复用本机缩略图。选择「首页」或按系统返回键可保留连接、选图和浏览位置 60 秒。「断开」会立即结束连接。
- **批量挑图。** 点「筛选」选择日期、JPEG、RAF 或只看未保存。读卡器使用文件修改日期。点「选未存」选中当前范围内能可靠识别、尚未保存的照片。已有选图会保留，保存前点「已选」可跨筛选核对。需要时才读取完整目录，读取中可以取消。照片很多的无线目录可能需要等待。
- **网格操作。** 先横滑再上下拖动可连续选取或取消一段照片。竖向滑动浏览。点列数可在 3、5、7 列间切换，窄屏最多 5 列。密集视图显示文件编号，RAF 额外标记 R。
- **先看大图。** 长按 JPEG 后点「看大图」，支持双击或双指缩放、拖动，显示可用的拍摄参数。预览按内存预算缩放。点「保存这张」只导入当前文件，其他选图会保留。最近查看的一张相机 JPEG 在当前连接内可直接复用，保存时保留相机提供的完整字节。已保存的照片优先从本机相册读取。RAF 只使用来源提供的缩略图。
- **中断后继续。** 开始批量保存时记下可识别的待传文件。下次通过同一方式打开同一来源，点「核对并续传」，可先看匹配结果再继续。已导入的照片会跳过，未完成的单个文件从头读取。日期缺失或无法唯一识别的文件请手动选取。尚未点保存的选图在断开后不保留。
- **核对像素。** 保存单张 JPEG 后显示文件的实际像素。收到的长边和短边均小于目录标注时，会提示检查机身的「调手机图尺寸」。目录未提供尺寸时无法自动判断是否缩小。

### 本机记录与清理

映渡从 1.4 起记录本应用导入的照片。旧版导入、其他应用保存或更换连接方式的照片可能再次出现。记录使用来源、文件名、时间、格式及可用的存储卡、文件尺寸等元数据生成摘要，并关联本机相册条目和文件长度。连接时会核对已保存文件是否仍在相册。更换存储卡、重设机身时钟或更改照片时，请核对选图，元数据相同的文件仍有可能混淆。

缩略图只放在应用私有缓存中，预算为 64 MiB、最多 2,048 张。大图预览最多保留最近一张临时 JPEG，切换大图、保存或结束连接时清理，异常退出的残留会在下次启动清理。首页「传图管理」可分别清除缩略图、待续传任务和已保存标记。不会删除手机相册和存储卡中的照片。这些记录和图片不会加入日志反馈。

### 连接不顺时

- 相机热点无需接入互联网。请保留此连接。相机通信使用对应 Wi-Fi 网络，其他应用可以继续使用手机流量。传输期间请保持映渡在前台。
- 无法通过蓝牙连接时，使用相机[回放菜单](https://fujifilm-dsc.com/zhs/manual/x-t3/playback/menu_playback/index.html)的「无线通信」，在映渡选择「手动连接 X-T3」。
- 使用数据线时，将机身连接模式设为 USB 读卡器，关机、接入 OTG 数据线、再开机。支持 PTP 的设备可用「USB 直连」。挂载为磁盘的相机或 SD 卡用「读卡器导入」选择 DCIM。RAF 建议用读卡器。

## 反馈问题

在首页点「日志反馈」，**写一句遇到的现象**，然后点「前往 GitHub 提交」。GitHub 会预填带 `[XTLog]` 的标题和日志正文。登录后检查内容，点提交。请保留标题前缀，方便集中查找。[GitHub 预填说明](https://docs.github.com/en/issues/tracking-your-work-with-issues/using-issues/creating-an-issue#creating-an-issue-from-a-url-query)

- 本地默认保留最近 32 条事件，可暂停或清空。只记录版本、Android API、步骤、相对毫秒数、必要的状态码及应用内错误位置。诊断日志不记录照片内容、文件名、地址、序列号、配对凭据或系统日志。
- 点击前往 GitHub 时，输入的问题和预览中的日志将通过链接传给 GitHub，可能出现在浏览记录里。**提交后内容公开，关联提交者的 GitHub 账号。** 请不要输入真实姓名、联系方式、配对码或其他隐私信息。设备上没有内置仓库令牌，也不会在后台上传。
- 没有网络时可复制或导出 TXT。预览、复制、导出与 GitHub 中的日志段相同。链接过长时只保留最近的完整记录。清空本机日志不会删除已导出或已公开的内容。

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
| `CRASH` | 可捕获的 Java 未处理异常类型和代码行。系统强杀、原生崩溃和内存耗尽可能没有记录 |

## Windows 构建与验证

使用 JDK 17 或更高版本、Python 3、PowerShell 7 和 Android SDK。设置 `JAVA_HOME`、`ANDROID_HOME`，安装 API 35 平台和 Build Tools 35.0.0。可用 `XT_BUILD_TOOLS` 指定其他兼容的构建工具路径。

```powershell
python -X utf8 build.py
./test.ps1
```

生成的 `build/aligned.apk` 尚未签名。需要安装时，把 `XT_KEY_DIR` 设为仓库外仅自己可读的持久目录，再执行 `python -X utf8 build.py sign`。第一次会在该目录创建本地签名材料，口令由当前 Windows 用户的 DPAPI 保护。签名文件和口令请单独保管，签名不同无法覆盖安装。包名为 `cn.xtlink.camera`。

Android 界面测试使用 Robolectric 4.14.1，测试脚本的 JVM 选项已在 JDK 25 上验证。首次准备依赖需访问 Maven Central 和 Android 的公开预构建仓库。使用 PowerShell 从工程根目录运行以下命令。

```powershell
Push-Location uitest
python deps.py
python androidxtest.py
pwsh -File ./smoke.ps1 -test All -app
if ($LASTEXITCODE) { throw 'Android tests failed' }
Pop-Location
```

单项测试可将 `All` 替换为 `GallerySmoke`、`FastWifiSmoke` 等类名。测试包含本地模拟相机、分块文件校验、Wi-Fi 和蜂窝网络并存、网络地址延迟、前台重连、图片字节一致性、缓存失效、换图保护、续传与反馈。蓝牙、入网授权和存储由模拟环境提供，测试不会发布 Issue。仍需真机确认初次配对、自动启动热点、不同固件、USB 兼容性及传输速度。

在模拟的 240 张照片目录中，首屏读取了 15 张缩略图，核对全卡信息没有触发原图下载。另一项测试先预览 2048 × 1200 JPEG 再保存，模拟相机只传输一次原文件，落盘字节与来源一致。这些是请求数量与文件一致性检查，不能据此估算实际连接时间或传输速率。

## 协议资料

这是独立项目，与富士公司没有隶属关系。无线连接参考 [X-T3 5.11 配对服务](https://github.com/tiredboffin/fffw/blob/master/ffbt/cfg/xt3-0511.yaml)、[libfuji](https://github.com/petabyt/libfuji/blob/8b1f56bb28c822b76eb23ee168afd727be877904/src/fuji.c) 和 [公开的富士相机通信记录](https://github.com/maam00/fujikit/blob/main/docs/FUJIFILM-PROTOCOL.md)。部分启动热点指令依据其他机型的测试记录实现。
