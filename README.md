# 福袋互助工具 · 安卓版（v1.13.0）

按 `D:\桌面\福袋互助工具_成品` 的功能完整实现的 Android 原生应用，直接安装即可使用。

- 安装包：`dist/FudaiHelper-v1.13.0.apk`（约 25.4 MB，已使用发布证书签名，v2 签名方案；体积增大是因为内置了 ML Kit 中文文字识别模型，可离线识别）
- 应用名称：福袋互助工具
- 包名：`com.fudai.helper`
- 适用系统：Android 7.0 及以上（minSdk 24，targetSdk 34，已适配 Android 14）
- 权限：网络访问（INTERNET、ACCESS_NETWORK_STATE）、WLAN 状态与开关（ACCESS_WIFI_STATE、CHANGE_WIFI_STATE）、读取相册图片（READ_MEDIA_IMAGES / READ_MEDIA_VISUAL_USER_SELECTED，Android 12 及以下为 READ_EXTERNAL_STORAGE）；「自动识别后删除照片」在 Android 9 及以下还需写存储权限（WRITE_EXTERNAL_STORAGE，maxSdk 28）；「📷拍照识别」调用系统相机（无需相机权限，临时照片经 FileProvider 写入应用缓存目录，识别后自动删除）；「汐汐工具」无障碍服务用于一键切换 WLAN / 飞行模式（通过无障碍控制中心磁贴）与识屏方案一（无障碍识屏，需 Android 11 及以上系统）；识屏另提供可自由切换的方案二（悬浮窗 + MediaProjection 录屏授权识屏），额外需要「显示在其他应用上层」悬浮窗权限（SYSTEM_ALERT_WINDOW）、前台服务与录屏前台服务权限（FOREGROUND_SERVICE、FOREGROUND_SERVICE_MEDIA_PROJECTION，服务类型 mediaProjection）以及 Android 13+ 的通知权限（POST_NOTIFICATIONS，用于显示录屏识屏前台服务通知）

## 一、功能对照（桌面版 → 安卓版）

| 桌面版功能 | 安卓版实现 |
| --- | --- |
| 1. 提交互助码 | 「提交」页：输入 8~9 位数字码（空格/逗号/换行分隔，可批量），按 1.5~3 秒随机间隔逐个提交，显示成功/失败原因；点「提交」后输入框自动清空，方便接着输入下一个；操作行左侧「清空」、右侧加长「提交」 |
| 2. 一键抢码（智能直达） | 「🚀抢码直达」按钮（在提交卡片标题行右侧）：点击后从队列抢 1 个互助码 → 自动复制到剪贴板 → 直接打开拼多多搜索该码使用（与网页版「智能直达」按钮的实现一致：`pinduoduo://com.xunmeng.pinduoduo/search_result.html?search_key=<码>`）；抢码页已移除，仅保留下方「智能直达」按钮 |
| 2.1 自动识别（新增） | 「自动识别」绿色按钮（在「🚀抢码直达」左侧）：点击后读取手机相册里最新的一张照片 → 本地离线 OCR 识别文字 → 提取其中的 9 位数字邀请码（支持 `348 487 712` 这种带空格的写法）→ 自动提交；识别到后日志/小弹窗会提示「已从最新照片识别到邀请码：xxxxxxxxx，自动提交」。若设置里「自动识别后删除识别成功的照片」为开启（默认开启），识别成功后立即删除这张照片，并在识别成功的提示后面附上「（已删除识别照片）」「（请在弹窗中确认删除识别照片）」「（未删除识别照片：…）」等删除结果文本 |
| 2.2 拍照识别（新增） | 「📷拍照识别」橙色按钮（在「自动识别」左侧）：调用系统相机拍一张照片（临时文件存放在应用缓存 `cache/camera/`，不进相册）→ 本地离线 OCR 识别 → 提取 9 位数字邀请码 → 自动提交；识别结束即删除临时照片；不需要相册权限，未拍/取消/识别失败都有提示 |
| 3. 查看队列 | 「队列」页：按指定条数（1~100）拉取最新未使用码，显示码 + 队列 ID |
| 4. 举报干扰码 | 「举报」页：输入码或队列 ID，工具会先在队列前 50 条里匹配到真实 ID，再提交举报（避免误举报） |
| 5. 查询码 | 「查询」页：输入 8~9 位数字码，查看该码是否使用/被谁使用/入队时间等状态 |
| 额外：检查是否被封（状态检测） | 顶部「状态检测」按钮：检测当前出口 IP、提交接口是否 403 封号、一键抢码接口是否可用，并显示状态徽标；按钮正下方靠右有两个小按钮「干坏事×1」「干坏事×N」 |
| 额外：干坏事×1（v1.9.4） | 顶部「状态检测」下方的小按钮「干坏事×1」：用「领取码 / onekey」接口（与抢码同款）连续领取并消耗最多 5 条码（只领不用、不跳转拼多多），每点一次执行一组、最多 5 条；不需要无障碍、不重置网络；结束时提示已消耗 X/5 条，遇到领取限流（429）/出口封禁（403）/连续失败会提前结束并给出原因；执行中可点日志里的「停止」中断 |
| 额外：干坏事×N（v1.9.4） | 同位置下方的「干坏事×N」：用「领取码 / onekey」接口把队列里的码连续领走消耗（只领不用、不跳转拼多多），默认每次 20 条，可在「设置」→「「干坏事×N」领取数量（条）」修改（1~100）；**每消耗 5 个自动执行一次「✈️重置」网络（飞行模式 开→关）后接着消耗**，需开启无障碍服务；遇出口被封（403）或触发领取限流（429，每个 IP 每分钟最多 5 条）也会自动重置网络后继续；执行中可点日志里的「停止」中断 |
| 额外：代理池 | 「设置」页：每行一条代理，支持 `http://[用户名:密码@]主机:端口` 与 `socks5://[用户名:密码@]主机:端口`；留空则使用本机网络直连 |
| 额外：参数设置 | 提交间隔（毫秒）、冷却时间（秒）、失败重试次数，均带校验并持久化保存 |
| 额外：识别后删除照片开关（新增） | 「设置」页新增开关「自动识别后删除识别成功的照片」，默认开启；拨动立即保存，点「保存设置」也会一并保存，「恢复默认」会重新打开它 |
| 额外：提交页网络开关显示开关（v1.9.3） | 「设置」页开关「在提交页显示 WLAN / 飞行模式功能」，默认开启；关闭后提交页不再显示 WLAN / 飞行模式状态区与两个网络按钮，拨动立即保存 |
| 额外：一键切换网络 | 「提交」页底部（需在设置里打开「在提交页显示 WLAN / 飞行模式功能」开关）：显示 WLAN / 飞行模式当前状态，按钮「开启/关闭 WLAN」与「✈️重置」；飞行模式按钮文案为「✈️重置」，点一次开启飞行模式、再点一次关闭（切换一次飞行模式来重置网络）；通过无障碍服务展开系统控制中心并点击对应磁贴实现 |
| 额外：输入法适配 | 输入时窗口不缩放，右下角日志开关与日志浮层位置固定，不会被输入法顶起 |
| 额外：隐藏/显示日志（v1.9.5 起悬浮式） | 启动 App 默认隐藏日志；屏幕右下角悬浮小按钮「显示日志 / 隐藏日志」，点开后深色日志浮层出现在开关正上方（左右与页面卡片对齐，各留 16dp，四角 18dp 圆角，以开关位置为原点缩放展开/收起），浮层直接叠在页面之上、不再收进上方内容区；再点按钮或点浮层外空白处收起 |
| 额外：结果小弹窗 | 日志隐藏时，提交和抢码的结果会用短暂的 Toast 小弹窗反馈：提交成功/失败、抢码成功/失败（含原因）；**提交成功（包括成功部分码的「提交完成：成功 X，失败 Y」）无论日志面板是否展开都会弹小弹窗**；其余失败/抢码消息在日志展开时不重复弹窗，看日志即可 |
| 额外：悬浮面板（v1.12.0，识屏 / 抢码 / 退出） | 默认使用悬浮窗 + 录屏授权方案，任意界面右侧出现一个可拖动的悬浮面板（默认开启），内含三个圆按钮：**红色「识屏」**（点一下截取当前屏幕 → 本地离线 OCR 提取 9 位数字码 → 自动提交；成功提示「识别XXXXXXXXX成功，已提交」，未识别到码/截屏失败/OCR 失败提示「识别失败」，提交被拒提示「识别XXXXXXXXX成功，提交失败：<原因>」）、**蓝色「抢码」**（一键直达：从队列抢 1 个码 → 复制 → 打开拼多多搜索该码）、**黑色「退出」**（关闭 App 所有界面与后台服务并结束进程，下次打开自动恢复悬浮面板）。识屏结果提示条为自绘悬浮层（屏幕下方居中、底部往上 150dp），在拼多多、微信、桌面等任何 App 界面上都能看到，约 3.2 秒后自动消失 |
| 额外：识屏开关 | 「设置」页开关「显示「识屏」悬浮球」，默认开启，拨动立即生效；默认方案为悬浮窗 + 录屏授权，首次启动只请求悬浮窗权限与系统录屏授权，不再弹无障碍授权弹窗；仅当用户手动切到无障碍识屏方案且服务未开启时，才弹一次引导框「开启「识屏」悬浮球」→「去开启」直达系统无障碍设置 |
| 额外：识屏方案切换（v1.10.0，v1.11.0 起默认方案二） | 「设置」页「识屏实现方案（可随时切换）」单选：「方案一：无障碍识屏（使用系统无障碍截图，需开启无障碍服务）」与「方案二：悬浮窗 + 录屏授权（MediaProjection，默认）」。切换立即保存并互斥生效：切到方案二时先授予悬浮窗权限、再同意系统录屏授权，录屏识屏以媒体投影前台服务运行，悬浮球与结果提示条改用系统悬浮窗（`TYPE_APPLICATION_OVERLAY`）；切回方案一时自动停止录屏服务并重新按无障碍显示悬浮球。方案二只作用于识屏，WLAN / 飞行模式切换仍使用无障碍服务；录屏会话仅在本次运行有效，重启 App 或被系统回收后点底部「启动 / 重新授权录屏识屏（方案二）」重新授权 |
| 额外：识屏结果提示时长（v1.10.0） | 「设置」页「识屏结果提示时长（秒）」输入框，默认 3.2 秒，可填 0.5 ~ 60 秒（支持小数），点「保存设置」后生效，「恢复默认」回到 3.2 秒；两种识屏方案共用这个时长 |

## 二、界面说明

顶部：标题「福袋互助工具」+ 副标题；再往下是出口状态徽标 + 右侧「状态检测」按钮，按钮正下方靠右是小按钮「干坏事×1」「干坏事×N」。日志开关悬浮在屏幕右下角。

中部：5 个分页按钮 —— **提交 / 队列 / 举报 / 查询 / 设置**，切换对应功能卡片。

提交卡片：「提交我的互助码」标题行右侧依次是橙色「📷拍照识别」、绿色「自动识别」和蓝色「🚀抢码直达」三个按钮；下面依次是输入框（占位文案「请输入数字」）、操作行（左侧浅色「清空」+ 右侧加长红色「提交」）、说明文字、WLAN/飞行模式状态区与「开启 WLAN」「✈️重置」两个网络按钮（该区域由「设置」里的显示开关控制，默认显示）。最新界面截图见 `docs/shot-v1.9.8.png`，识屏结果提示条见 `docs/shot-screen-ball-overlay.png`。

设置卡片：代理输入框 → 「自动识别后删除识别成功的照片」开关（默认开启，截图见 `docs/shot-settings-delete-switch.png`）→ 「在提交页显示 WLAN / 飞行模式功能」开关（默认开启）→ 「显示「识屏」悬浮球」开关（默认开启）→ 「识屏实现方案（可随时切换）」单选（方案一：无障碍识屏；方案二：悬浮窗 + 录屏授权，默认）→ 当前方案状态说明与「启动 / 重新授权录屏识屏」按钮（仅方案二时显示）→ 「识屏结果提示时长（秒）」（默认 3.2，范围 0.5~60）→ 提交间隔 / 冷却 / 重试次数 → 「「干坏事×N」领取数量（条）」（默认 20，范围 1~100，每消耗 5 个自动重置网络后继续）→ 「保存设置」「恢复默认」。

右下角与日志浮层：右下角悬浮一个「显示日志 / 隐藏日志」小按钮；点开后深色「运行日志」浮层出现在按钮正上方，左右与页面卡片对齐（各 16dp），四角 18dp 圆角，直接浮在页面之上（不再收进上方内容区）；以开关位置为原点做缩放+淡入展开，收起时反向动画。浮层内实时滚动显示每一步结果（带时间戳），右侧「停止 / 复制 / 清空」三个可点文字；任务进行中点「停止」，会在当前请求结束后停下；点浮层外空白处或再点按钮即可收起。日志处于隐藏状态时，提交成功、提交失败、抢码成功、抢码失败都会在屏幕底部短暂弹出结果小弹窗（例如「✓ 提交成功 1 个互助码」「✓ 抢到 351657991，正在直达拼多多」「✗ 提交失败：…」）。另有可拖动的三按钮悬浮面板（默认开启，可在设置里关闭）：红色「识屏」在任意界面点一下即可识别当前屏幕的 9 位码并提交，蓝色「抢码」一键直达拼多多，黑色「退出」关闭整个 App；识屏结果显示在屏幕下方居中的自绘悬浮提示条里，任何 App 界面上都能看到；结果文案为「识别XXXXXXXXX成功，已提交」/「识别失败」/「识别XXXXXXXXX成功，提交失败：<原因>」，默认停留约 3.2 秒（可在「设置」→「识屏结果提示时长（秒）」自定义 0.5~60 秒，两种识屏方案共用），示例见 `docs/shot-screen-ball-overlay.png`。

## 三、使用方法（手机端）

1. 把 `FudaiHelper-v1.13.0.apk` 传到手机（微信/QQ 传文件、数据线、网盘均可），点击安装；系统提示「未知来源应用」时允许安装即可。打开后默认不显示日志面板，需要看详细过程时点右下角「显示日志」。首次打开默认走悬浮窗 + 录屏授权流程：先授予「显示在其他应用上层」悬浮窗权限，再在系统弹窗点「立即开始 / 允许」同意录屏，回到 App 即出现可拖动的悬浮面板（红色「识屏」、蓝色「抢码」、黑色「退出」）；不再弹无障碍授权弹窗。只有手动切到「无障碍识屏」方案时才会引导开启无障碍服务（系统里显示为「汐汐工具」）。不需要悬浮面板可在「设置」里关闭「显示「识屏」悬浮球」。
2. 打开 App，先点 **「状态检测」**：
   - 显示 ✅ 出口未被封：可直接提交互助码；
   - 显示 ❌ 出口已被封：本机当前网络出口 IP 被目标站限制（封号按真实出口 IP 计算），可切换数据/WiFi 网络，或在「设置」里填入可用代理后再检测；
   - 日志同时会显示一键抢码接口是否可用（抢码接口不受封号影响）。
3. 按需使用各分页：
   - **自动识别**：在拼多多里把带互助码的画面截屏（保证它是相册里最新的一张照片），回到 App 点绿色「自动识别」。首次会弹出相册权限请求：Android 13+ 选「允许」；Android 14 如出现「选择照片」选项，请选择「允许访问所有照片」（只授权部分照片时可能读不到最新截图）。App 会在后台读取最新照片、离线识别出 9 位数字并自动提交，结果看日志或小弹窗；没识别到 9 位数字会提示「✗ 最新照片里没识别到 9 位数字」。如果设置里「自动识别后删除识别成功的照片」是开启的（默认开启），识别成功后这张照片会被删除：Android 11+ 会先弹出系统确认框（提示文本显示「（请在弹窗中确认删除识别照片）」），点允许后提示「✓ 已删除识别照片」；取消则提示「未删除识别照片」。
   - **📷拍照识别**：点橙色「📷拍照识别」→ 系统相机自动打开 → 拍下带 9 位互助码的画面（截图、纸面或另一部手机屏幕均可）→ 确认照片 → 返回 App 自动离线识别并提交；照片只是缓存里的临时文件，识别结束即删除，不写入相册。拍照取消、没拍到数字都会给出对应提示。
   - **识屏悬浮球（方案一：无障碍识屏）**（Android 11+）：开启「汐汐工具」无障碍服务后，屏幕右侧出现可按住拖动的红色「识屏」圆球（「设置」→「显示「识屏」悬浮球」可关闭/开启，默认开启）。在拼多多邀请码弹窗、微信里别人发来的截图等任何界面点一下圆球 → 截取当前屏幕 → 本地离线识别其中的 9 位数字码 → 自动提交到队列；识别成功提示「识别XXXXXXXXX成功，已提交」，屏幕里没有 9 位码（或截屏/识别失败）提示「识别失败」，提交被拒提示「识别XXXXXXXXX成功，提交失败：<原因>」。提示条为自绘悬浮层（屏幕下方居中，默认停留 3.2 秒，可在设置里改 0.5~60 秒），在别的 App 里也能看到；打开「显示日志」可在工具 App 内看到详细日志。
   - **识屏悬浮球（方案二：悬浮窗 + MediaProjection 录屏授权，默认）**：默认就是此方案；若从方案一切过来，在「设置」→「识屏实现方案」选「方案二：悬浮窗 + 录屏授权（MediaProjection）」，按提示先授予「显示在其他应用上层」悬浮窗权限，再在系统录屏授权弹窗点「立即开始 / 允许」（Android 13+ 如提示通知权限，仅用于显示录屏识屏前台服务通知）。授权后屏幕右侧出现同样的红色「识屏」圆球，点一下由 MediaProjection 截取当前屏幕并走同一套 OCR + 自动提交逻辑与同款结果悬浮提示条。录屏会话只在本次运行有效：重启 App、切换回方案一、点通知里的「停止识屏」或被系统回收后都会停止，需要时在设置页点「启动 / 重新授权录屏识屏」重新授权。
   - **提交**：粘贴互助码（多个用空格/逗号/换行分隔）→ 点「提交」，输入框立即自动清空，进度与结果看底部日志（隐藏日志时看小弹窗）；可随时点「停止」。提交失败时按原因自动处理：被限频则等待冷却（默认 62 秒）后重试；码过期/页面已失效则短暂等待后重试；封号且有代理则自动换下一条代理重试。标题行右侧蓝色「🚀抢码直达」按钮不用切页即可抢码直达拼多多。
   - **🚀抢码直达**：点「🚀抢码直达」→ 抢 1 个码后自动复制并直接跳到拼多多搜索该码（网页版「智能直达」同款链接 `pinduoduo://com.xunmeng.pinduoduo/search_result.html?search_key=<码>`）；未安装拼多多或未能直达时会提示并保留剪贴板里的码，可到拼多多搜索框粘贴使用。隐藏日志时同样有小弹窗提示成功或失败原因。
   - **网络开关**（在「提交」页底部）：状态文字显示 WLAN、飞行模式当前状态与辅助服务是否开启；点「开启/关闭 WLAN」「✈️重置」即可一键切换，其中「✈️重置」点一次开启飞行模式，再点一次关闭。
     - 首次使用需开启无障碍服务：点状态文字（或提示中的「辅助服务：未开启（点此开启）」）→「去开启」→ 系统设置 → 更多设置 → 无障碍 → 已下载的应用（或已安装的服务）→ 福袋互助工具 → 开启。
     - 小米 / HyperOS：若开关灰色或提示受限，请到 系统设置 → 应用设置 → 应用管理 → 福袋互助工具 → 右上角 ⋮ → 允许受限设置，再回来开启。
     - 切换过程会自动展开系统控制中心、点击磁贴并关闭控制中心回到 App（约 2~5 秒），期间请先解锁屏幕，不要手动操作手机。
   - **干坏事×1**（顶部「状态检测」正下方的小按钮）：点「干坏事×1」→ 工具用「领取码」接口（与抢码同款，每个 IP 每分钟最多 5 条）连续领取并消耗最多 5 个码（只领不用、不跳转拼多多），不需要无障碍、不重置网络；日志显示每条消耗结果与进度（如「✓ 已消耗 <码>（id=<id>）　1/5」），结束弹「✓ 干坏事×1 完成：已消耗 X/5 条码（未使用）」；遇到限流/封禁/连续失败会提前结束并提示原因。
   - **干坏事×N**（在「干坏事×1」正下方）：点「干坏事×N」→ 用同一接口逐条领取并消耗队列里的码，默认 20 条（在「设置」→「「干坏事×N」领取数量（条）」修改，1~100）；**每消耗 5 个自动用「✈️重置」网络（飞行模式 开→关）后继续**，因此需要先开启无障碍服务（点状态文字可去开启；仅无障碍识屏方案需要）；遇出口被封或触发「每分钟 5 个」领取限流也会自动重置网络后重试；执行中可点日志里的「停止」中止。
   - **队列**：填条数 → 点「获取最新队列」。
   - **举报**：填码或队列 ID → 点「开始举报」，日志会打印匹配到的队列 ID 与举报结果。
   - **查询**：填 8~9 位数字码 → 点「查询状态」。
   - **设置**：
     - 代理列表：每行一条，如 `http://1.2.3.4:8080`、`http://user:pass@1.2.3.4:8080`、`socks5://5.6.7.8:1080`；`#` 开头的行视为注释；留空则直连。填好后点「保存设置」。
     - 提交间隔：最小/最大毫秒（默认 1500 / 3000）；
     - 冷却时间：遇到频率限制等待的秒数（默认 62 秒）；
     - 失败重试次数：默认 3 次；
     - 自动识别后删除识别成功的照片：默认开启；拨动开关立即生效并保存；开启后「自动识别」认出 9 位码就会删除那张相册照片（见上文「自动识别」步骤）；
     - 在提交页显示 WLAN / 飞行模式功能：默认开启；关闭后提交页隐藏 WLAN / 飞行模式状态区和两个网络按钮（「干坏事×1」「干坏事×N」始终显示）；拨动立即保存；
     - 显示「识屏」悬浮球：默认开启；关闭后红色「识屏」悬浮球立即隐藏，重新打开立即显示；拨动即保存；
     - 「干坏事×N」领取数量：每次执行连续消耗的条数，默认 20，范围 1~100（需要无障碍服务）；
     - 「恢复默认」一键还原（含把删除照片开关、提交页显示 WLAN / 飞行模式功能、显示「识屏」悬浮球都恢复为开启，干坏事×N 数量恢复为 20）。
4. 所有设置自动保存在手机本地（SharedPreferences），下次打开仍在。

## 四、实现要点

- **纯原生 Java**：不依赖 WebView、不依赖第三方网络库；HTTP 协议用标准 Socket 手写实现，支持
  - 直连 HTTP/1.1
  - HTTP 代理（CONNECT 隧道 + Basic 代理认证）
  - SOCKS5 代理（无认证或用户名/密码认证，IPv4/IPv6/域名）
  - 响应解析：Content-Length、Transfer-Encoding: chunked、gzip、多 Set-Cookie
- 完整复刻桌面版的协议细节：`get_token` 获取会话与 device_uid Cookie、`add` 提交（带 honeypot 空字段、随机 X-Forwarded-For、Origin/Referer）、`onekey` 抢码、`get` 队列、`mycode` 查询、`report` 举报；封号识别兼容转义后的 `\u` 提示文本；4 条移动端 User-Agent 轮换。
- 线程模型：单线程任务队列 + 主线程 Handler 更新界面，同一时间只跑一个任务，防止误触重复请求；停止按钮可中断等待与重试。
- 日志：环形缓存 800 行，自动滚动到底部，支持整份复制。
- 代理池：按顺序轮转；某次提交遇到封号且配置了多条代理时，自动切到下一条代理重新获取会话并重试。
- 网络清除文本流量：目标站为 `http://`，Manifest 中已设置 `usesCleartextTraffic="true"`。
- **智能直达**：复刻网页版 `onekeyJump()`：`GET api.php?action=onekey`（同源会话）取 `number` → 复制到剪贴板 → 打开 `pinduoduo://com.xunmeng.pinduoduo/search_result.html?search_key=<encodeURIComponent(number)>`（Intent 显式指定包名，失败时退回拉起拼多多主界面并提示粘贴）。Manifest 中加了 `<queries>` 声明以便 Android 11+ 查询/拉起拼多多。
- **自动识别（v1.6.0 起，v1.7.0 增强）**：`PhotoCodeReader.recognizeLatest(Context)` 用 MediaStore 查询 `Images.Media.EXTERNAL_CONTENT_URI`（按 `DATE_ADDED DESC, _ID DESC` 取第一条）得到相册最新照片，返回 `Result{code, photoUri}`；`PhotoCodeReader.recognizeCode(Context, Uri)` 用于识别指定图片（相机临时照片）。输入 `InputImage.fromFilePath` 交给 ML Kit 中文文字识别（`com.google.mlkit:text-recognition-chinese:16.0.1`，`ChineseTextRecognizerOptions`，模型随 APK 打包、离线运行，30 秒超时）；`extractCode` 优先取行高最大的一行，`extractCodeFromString` 先匹配 `\d[\d \t\u00A0\u3000-]{5,20}\d` 去掉非数字后长度为 9 的候选（支持 `348 487 712` 这类带空格/短横线的写法），再兜底独立 9 位数字（不匹配 8 位或 10 位以上）。`MainActivity` 有 Android 13+ / Android 14 部分照片授权 / Android 12 及以下的相册权限申请流程（`onAutoRecognizeClick` + `onRequestPermissionsResult`；Android 9 及以下在开启删除开关时一并申请 `WRITE_EXTERNAL_STORAGE`），识别成功后调用与手动提交共用的 `runSubmitCodes()` 自动提交。
- **识别后删除照片（v1.7.0）**：`MainActivity.deleteRecognizedPhoto(Uri)` 在任务线程先尝试 `ContentResolver.delete(uri, null, null)`；Android 11+ 捕获 `SecurityException` 后用 `MediaStore.createDeleteRequest(resolver, [uri])` 发系统删除确认（`startIntentSenderForResult`，请求码 `REQ_DELETE_PHOTO=32`，结果在 `onActivityResult` 里提示「✓ 已删除识别照片 / 未删除识别照片」）；Android 10 用 `RecoverableSecurityException.getUserAction().getActionIntent().getIntentSender()`；返回文本（已删除 / 请在弹窗中确认 / 未删除原因）会附加在识别成功日志与通知后面。开关状态存于 SharedPreferences 键 `delete_recognized_photo`，默认 `true`；`swDeleteRecognized` 的 `OnCheckedChangeListener` 拨动即写盘，`saveSettings()`/`resetSettings()` 也会同步读写。
- **📷拍照识别（v1.7.0）**：`onCameraRecognizeClick()` 用 `Intent(MediaStore.ACTION_IMAGE_CAPTURE)` + `EXTRA_OUTPUT`（`FileProvider.getUriForFile(this, getPackageName()+".fileprovider", file)`，`FileProvider` 在 Manifest 中以 `${applicationId}.fileprovider` 注册、`res/xml/file_paths.xml` 暴露 `<cache-path name="camera" path="camera/" />`，临时文件 `cache/camera/capture_<时间戳>.jpg`，并加 `FLAG_GRANT_WRITE_URI_PERMISSION|FLAG_GRANT_READ_URI_PERMISSION`）打开系统相机；`onActivityResult`（`REQ_TAKE_PHOTO=33`）取到照片后走 `recognizeCapturedPhotoAndSubmit(File)`：`PhotoCodeReader.recognizeCode(context, Uri.fromFile(photo))` → 9 位码 → `runSubmitCodes()`；`finally` 里 `deleteCacheFile(photo)` 清理临时文件；取消/空文件也会清理并提示「已取消拍照」。Manifest 的 `<queries>` 中声明了 `IMAGE_CAPTURE` intent 以适配 Android 11+ 包可见性，无需相机权限。
- **提交成功通知（v1.7.0）**：`notifyResult(String msg, boolean always)` 在 `always=true` 时无视 `logVisible` 一律弹 Toast；`runSubmitCodes()` 中「✓ 提交成功 N 个互助码」与「提交完成：成功 X，失败 Y」两个分支改为 `notifyResult(..., true)`，解决日志面板展开时提交成功没有任何提示的问题。
- **识屏悬浮球与结果悬浮提示（v1.9.6 起，v1.9.8 完善）**：`NetworkToggleService`（AccessibilityService，`res/xml/accessibility_service_config.xml` 设 `android:canTakeScreenshot="true"`）在 `onServiceConnected` 中调用 `syncScreenBall()`：读取 `fudai_prefs` 的 `show_screen_ball`（默认 true），用 `WindowManager.addView` 添加 `TYPE_ACCESSIBILITY_OVERLAY` 的可按住拖动圆球 `TextView`（50dp 圆形、0xE6E0584A 红底白字「识屏」）；`refreshScreenBall()` 供设置开关即时生效。点按圆球 → `takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), TakeScreenshotCallback)`（API 30+）→ `Bitmap.wrapHardwareBuffer` 拷贝为 ARGB_8888 → 后台线程 `PhotoCodeReader.recognizeBitmapOutcome(bitmap)`（`extractCode` 增加「同一 TextBlock 内各行拼接」「整段文本去换行」两种兜底，适配拼多多弹窗里「344 225 850」被 OCR 拆成多行/多块的情况）→ `HelperApi.submitCodes(Collections.singletonList(code), ...)`；提示文案：成功「识别<码>成功，已提交」，失败/无码统一「识别失败」（详细原因写入日志），提交被拒「识别<码>成功，提交失败：<原因>」。识别结果通知不用系统 Toast，而是 `showResultOverlay(msg)`：再添加一个 `TYPE_ACCESSIBILITY_OVERLAY`、`FLAG_NOT_FOCUSABLE|FLAG_NOT_TOUCHABLE` 的深色圆角提示条，`Gravity.BOTTOM|CENTER_HORIZONTAL`、`y = 150dp`（屏幕偏下），3.2 秒后自动移除——小米/HyperOS 会拦截后台 Toast，自绘悬浮层即可在任意 App 界面显示结果。截图失败、识别异常、未识别到码、提交结果都通过 `MainActivity.relayLog()` 写入 App 日志。`MainActivity.maybeGuideScreenBall()` 在启动时若识屏开关开启但无障碍服务未连接，弹一次「开启「识屏」悬浮球」引导框（「去开启」跳系统无障碍设置）。
- **识屏方案二：悬浮窗 + MediaProjection（v1.10.0）**：`ScreenUiKit` 统一封装悬浮球与结果提示条的 `WindowManager` 逻辑（构造参数传窗口类型：无障碍方案用 `TYPE_ACCESSIBILITY_OVERLAY`，录屏方案用 `TYPE_APPLICATION_OVERLAY`；位置/拖动/锚定与提示条文案逻辑不变），`ScreenOcrTask.recognizeAndSubmit(bitmap, cb)` 统一做后台 OCR（`PhotoCodeReader.recognizeBitmapOutcome`）+ `HelperApi.submitCodes` 提交 + 主线程回调结果文案，两种方案共用。`ScreenProjectionService`（前台服务，`foregroundServiceType="mediaProjection"`，通知渠道「识屏录屏服务」）在 `onStartCommand` 里 `ServiceCompat.startForeground(...)` 后由 `MediaProjectionManager.getMediaProjection(resultCode, data)` 取会话，先 `registerCallback` 再 `createVirtualDisplay` + `ImageReader`（RGBA_8888，按真实屏幕分辨率，约 80ms 节流，只保留最新一帧）；点悬浮球时隐藏球与提示条、等 220ms 取最新帧拷贝成 `Bitmap` 后交给 `ScreenOcrTask`，完成后显示结果并恢复悬浮球；通知带「停止识屏」动作。`MainActivity` 的设置项「识屏实现方案」用 `RadioGroup`（偏好键 `screen_capture_mode_v2`，值 `accessibility` / `projection`，默认 `projection`），切换即保存：切到方案二时检查 `Settings.canDrawOverlays`（没有则跳到 `ACTION_MANAGE_OVERLAY_PERMISSION` 授权页，`onResume` 回来后继续）→ 必要时申请 `POST_NOTIFICATIONS` → `MediaProjectionManager.createScreenCaptureIntent()` 发起系统录屏授权（请求码 `REQ_SCREEN_PROJECTION=34`）→ 启动/重启 `ScreenProjectionService` 并显示「启动 / 重新授权录屏识屏（方案二）」按钮与状态文字；切回方案一调用 `ScreenProjectionService.stopIfRunning()` 并刷新无障碍悬浮球。若录屏会话已在运行则先停止、延迟 700ms 再启动新会话，避免旧会话 `onDestroy` 清理新实例。`NetworkToggleService` 的识屏悬浮球/提示条/截屏处理改为委托 `ScreenUiKit` 与 `ScreenOcrTask`，网络开关磁贴逻辑不变。结果提示时长偏好键 `screen_result_duration_ms`（默认 3200，`ScreenUiKit` 读取并限制在 500~60000ms），设置页输入框单位为秒（默认 3.2，支持小数），校验不通过提示「识屏结果提示时长须为 0.5 ~ 60 之间的秒数」。
- **WLAN / 飞行模式一键切换**：Android 10+ 普通应用无法直接调用 `WifiManager.setWifiEnabled` 或系统飞行模式广播，本应用内置无障碍服务 `NetworkToggleService`（仅监听包名 `com.android.systemui` 的窗口）：用户点按钮 → 服务 `GLOBAL_ACTION_QUICK_SETTINGS` 展开控制中心 → 在视图树里按 content-desc / text（WLAN、无线局域网、wi-fi、飞行模式、airplane 等）找到磁贴或可点击父节点 → `ACTION_CLICK`（失败则用无障碍手势点击坐标）→ 轮询状态确认 → 广播 `CLOSE_SYSTEM_DIALOGS` 关闭控制中心并返回 App；若仍停留在控制中心则 BACK 并重新拉起 MainActivity。Android 9 及以下 WLAN 直接走 `WifiManager.setWifiEnabled`。状态文字与 WLAN 按钮文案随实际状态刷新，飞行模式按钮文案固定为「✈️重置」。
- **输入法适配**：`MainActivity` 设置 `windowSoftInputMode="adjustNothing"`，输入法弹出时窗口不缩放，右下角日志开关与日志浮层位置固定、不会被顶起。
- **隐藏/显示日志（v1.9.4 浮层化）**：日志视图从主布局移出到 `res/layout/popup_log.xml`（`logPanel` 230dp 高、`bg_log` 四角统一 18dp 圆角），`MainActivity.setupLogPopup()` 里 inflate 成 `PopupWindow`（宽 = 屏宽 − 32dp，`ColorDrawable` 透明背景 + `outsideTouchable` + `focusable`）；`btnToggleLog` 作为悬浮按钮放在根 `FrameLayout`（`rootContainer`）的 `bottom|end`（marginEnd 16dp、marginBottom 20dp）。`showLogPopup()` 用 `showAtLocation(rootContainer, Gravity.BOTTOM|Gravity.END, 16dp, bottomOffset)` 把日志框贴在开关正上方，`bottomOffset` 由开关在屏幕上的实际位置算出；缩放原点设为日志框右下角（即开关位置），200ms `DecelerateInterpolator` 从 0.2 缩放到 1 并淡入；收起时 150ms 反向动画后 `dismiss`。浮层直接叠在页面之上：v1.9.5 起不再通过 `setContentBottomMargin()` 挤压/收进上方内容区（`contentArea` 相关逻辑已移除），日志框只在右下角约 230dp 高度范围内显示、不遮挡其他组件。`logVisible` 初始 `false`，`onCreate()` 在 `bindViews()` 后调用 `applyLogVisibility()`，每次启动默认隐藏；点浮层外空白处或返回键由 `OnDismissListener` 同步按钮文案为「显示日志」并在 `onPause`/`onDestroy` 里收起浮层。
- **提交后清空输入框**：`startSubmit()` 校验通过后、发起任务前立即 `etCodes.setText("")`。
- **结果小弹窗反馈**：`notifyResult(msg)` 默认只在日志隐藏时用 `Toast.LENGTH_SHORT` 弹出；`notifyResult(msg, true)` 则无视日志面板状态强制弹出（提交成功分支使用）。`runSubmitCodes()` 统计成功/失败条数与首条失败原因（全成功「✓ 提交成功 N 个互助码」、混合「提交完成：成功 X，失败 Y」、全失败「✗ 提交失败：<原因>」、停止「已停止提交」）；`startGrab()` 捕获失败原因弹「✗ 抢码失败：<原因>」，成功弹「✓ 抢到 <code>，正在直达拼多多」后再跳转拼多多；`runTask` 异常分支同样弹出「✗ 出错：<原因>」。
- **干坏事×1（v1.9.4）**：`HelperApi.consumeBatch(int target, BooleanSupplier stop, Logger log)` 在任务线程循环调用 `grabOne()`（`POST api.php?action=onekey`，返回的码即从队列被领走、视为消耗，不跳转拼多多），每成功 1 条按 `getMinInterval()~getMaxInterval()` 随机间隔继续，直到消耗满 `target = HelperApi.CONSUME_BATCH(5)` 条或遇到 429 限流 / 403 封禁 / 连续 3 次失败提前结束，返回 `ConsumeResult{consumed, error, stopped}`；不需要无障碍、不重置网络。`MainActivity.startBadThingOnce()` 调它并把结果（`✓ 干坏事×1 完成：已消耗 X/5 条码（未使用）` / `✗ 干坏事×1：已消耗 X/5 条 — <原因>` / 已停止）用 `notifyResult(..., true)` 强制弹出 Toast。
- **干坏事×N（v1.9.2 改版，改为独立按钮）**：`HelperApi.consumeQueueByGrab(int target, BooleanSupplier stop, Logger log, ResetAction resetAction)` 同上循环调用 `grabOne()`；**每成功消耗 5 个（`CONSUME_BATCH = 5`）就调用 `MainActivity.performNetworkReset()`：确认无障碍服务空闲 → 打开飞行模式（`NetworkToggleService.toggleAirplane()` 展开控制中心点击飞行模式磁贴）→ 等待 1.8 秒 → 再关闭飞行模式 → 轮询 `ConnectivityManager` 等到有网络出口恢复（最长 25 秒），然后继续领取**；遇到 429/提示频繁/每分钟也会重置网络后继续；遇到 403/封禁同样重置网络重试（连续 3 次重置仍被封才报错退出）；连续领取失败 6 次会报错退出。`MainActivity.startBadThingN()` 读取 `etBadCount`（`readInt`，默认 20，范围 1~100），若无障碍服务未开启则提示先开启，否则 `runTask("干坏事×N", …)` 调用上述方法并强制弹 Toast。数量保存在 SharedPreferences 键 `bad_count`，默认 20。
- **✈️重置（v1.8.0）**：飞行模式按钮文案固定为「✈️重置」，实际行为仍为切换飞行模式（点一次开、再点一次关），复用 `NetworkToggleService` 的磁贴点击逻辑。
- **顶部按钮布局（v1.9.0 起，v1.9.3 起两个小按钮）**：顶部状态区为上下两层：上层左侧 `tvIpStatus`（weight 1）+ 右侧按钮 `btnCheckIp`（文案「状态检测」，TonalButton 12sp）；下层靠右竖直排列两个小按钮 `btnBadThingOnce`（「干坏事×1」）与 `btnBadThingN`（「干坏事×N」，marginTop 3dp），均为 TonalButton 11sp、wrap + `layout_gravity="end"`、padding 10/3dp、inset 0；提交卡片里不再有「干坏事」按钮。
- **提交页按钮布局（v1.7.0 起）**：标题行 `LinearLayout` 内左侧是标题 `tvSubmitTitle`（weight 1），右侧依次为橙色「📷拍照识别」`btnCameraRecognize`（`@color/orange` `#EF6C00`）、绿色「自动识别」`btnAutoRecognize`（`@color/ok` `#2E7D32`）和蓝色「🚀抢码直达」`btnDirectPdd`（`@color/blue` `#1976D2`），三个按钮均为白字 11sp、padding 6dp/5dp、minWidth/minHeight 0、inset 0，彼此间距 4dp；操作行内左侧是浅色「清空」`btnClearCodes`（wrap，文字 14sp）和右侧红色「提交」`btnSubmit`（weight 1，占满剩余宽度，文字 15sp）；提交输入框 `etCodes` 占位文案为「请输入数字」。顶部页签只有 提交/队列/举报/查询/设置。

## 五、项目结构

```
fudai-helper-android/
├─ app/
│  ├─ build.gradle                     # 模块配置（AGP 8.5.2、Java 17、release 签名，ML Kit 中文 OCR 依赖）
│  ├─ proguard-rules.pro
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/fudai/helper/
│     │  ├─ MainActivity.java          # 界面、任务调度、设置持久化、日志、智能直达跳转、结果弹窗、自动/拍照识别与照片删除流程
│     │  ├─ HelperApi.java             # 协议实现：Socket HTTP/SOCKS5 客户端 + 各接口逻辑
│     │  ├─ PhotoCodeReader.java       # 相册最新照片/指定图片 + ML Kit 中文 OCR + 提取 9 位邀请码
│     │  ├─ NetworkToggleService.java  # 无障碍服务：一键切换 WLAN / 飞行模式 + 识屏方案一（无障碍截屏、悬浮球与结果提示条，委托 ScreenUiKit/ScreenOcrTask）
│     │  ├─ ScreenUiKit.java           # 悬浮球 + 结果提示条通用实现（窗口类型可传无障碍悬浮层或系统悬浮窗；读取提示时长设置）
│     │  ├─ ScreenOcrTask.java         # 识屏公共流程：截屏 Bitmap -> 本地 OCR -> submitCodes -> 主线程回调结果文案
│     │  └─ ScreenProjectionService.java # 识屏方案二：悬浮窗 + MediaProjection 录屏授权前台服务（VirtualDisplay + ImageReader 取帧）
│     └─ res/                          # 布局（含日志浮层 popup_log.xml）、主题、颜色、图标、无障碍配置（res/xml/accessibility_service_config.xml）与拍照 FileProvider 路径（res/xml/file_paths.xml）
├─ keystore/fudai.jks                  # 发布签名密钥（别名 fudai，口令 fudai2026）
├─ dist/FudaiHelper-v1.13.0.apk        # 最新成品安装包（v1.0.0~v1.12.0 保留在同目录）
├─ docs/                               # 图标预览、界面截图（shot-v1.9.8.png、shot-screen-ball-overlay.png 等）、历史版本截图及拍照识别/设置页开关截图
├─ build.gradle / settings.gradle / gradle.properties / local.properties
└─ README_安卓版.md
```

## 六、重新构建

构建工具链放在 `D:\AI\workspace\_toolchain`（JDK 17、Gradle 8.7、Android SDK platform 34 / build-tools 34.0.0）：

```powershell
$tc = 'D:\AI\workspace\_toolchain'
$proj = 'D:\AI\workspace\fudai-helper-android'
$env:JAVA_HOME = "$tc\jdk\jdk-17.0.2"
$env:ANDROID_HOME = "$tc\android-sdk"
$env:ANDROID_SDK_ROOT = "$tc\android-sdk"
$env:ANDROID_USER_HOME = "$tc\.android"
$env:GRADLE_USER_HOME = "$tc\.gradle"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
& "$tc\gradle\gradle-8.7\bin\gradle.bat" -p $proj assembleRelease --no-daemon --console=plain
```

产物在 `app\build\outputs\apk\release\app-release.apk`，复制到 `dist\` 即可分发。

签名密钥信息（`keystore\fudai.jks`）：
- keystore 口令 / key 口令：`fudai2026`
- 别名：`fudai`
- 证书：`CN=Fudai Helper, OU=Mobile, O=Fudai, L=Suzhou, ST=Jiangsu, C=CN`
- APK 签名校验：v2 方案通过；证书 SHA-256 `d04b0985e47775028e626e5ac0564016d283a57184145313b62a0fbc4a7fb993`

> 后续要发新版本需用同一密钥签名才能覆盖安装；若公开分发，建议换成自己的密钥并妥善保管。

## 七、验证记录

- `gradle assembleRelease` 构建成功（Gradle 8.7 + JDK 17 + AGP 8.5.2）。
- `apksigner verify`：Verifies（v2 签名通过），证书信息如上。
- v1.0.0 构建的 `aapt2 dump badging`：`com.fudai.helper`，versionName 1.0.0，minSdk 24，targetSdk 34，label 福袋互助工具，launchable 为 `com.fudai.helper.MainActivity`。
- 真机冒烟（型号 M098FE，Android 17 / API 37）：`adb install -r` 成功；启动后界面渲染正常，无崩溃日志；实际执行一次「一键抢码 1 次」成功从队列抢到 1 个码并显示在日志中（`345141395`，id `14938614`），证明确实连通目标站并完成了完整请求、解析与界面更新链路。
- **v1.1.0 真机回归**（同一台 Redmi / HyperOS，Android 17）：
  - 智能直达：点「抢码并直达拼多多」→ 成功抢码（如 `350337177`，id `14939732`）→ 日志显示「已复制，正在打开拼多多直达」→ 前台切到 `com.xunmeng.pinduoduo/.activity.NewPageActivity` 并显示拼多多活动页。
  - WLAN 开关：点「开启 WLAN」→ `cmd wifi status` 为 `Wifi is enabled`，界面状态与按钮同步更新；点「关闭 WLAN」→ `Wifi is disabled`。
  - 飞行模式开关：点「开启飞行模式」→ `airplane_mode_on=1`、`cmd connectivity airplane-mode` 为 `enabled`；点「关闭飞行模式」→ 恢复为 `0` / `disabled`，状态回到关闭。
  - 输入法：点击输入框弹出输入法后，`tvLog` 控件 bounds 在弹出前后完全一致（`[42,2141][1176,2518]`），底部日志未被顶起。
  - 界面/状态：`aapt` 显示 versionCode 2 / versionName 1.1.0；无障碍服务绑定正常（`dumpsys accessibility` 显示 Bound services: 汐汐工具）。
- **v1.2.0 真机回归**（同一台 Redmi / HyperOS，Android 17）：
  - `aapt2 dump badging`：versionCode 3 / versionName 1.2.0；`apksigner verify`：v2 签名通过，证书 SHA-256 同上；APK 大小 4,676,381 字节，SHA-256 `789E43AAFB20D0A6E896DA1460474104FCD2A6A9D212B80F05F5C01201BED7EE`。
  - 隐藏/显示日志：点标题栏右侧「隐藏日志」→ 按钮变「显示日志」，`logPanel / tvLog` 从界面层级中消失；再点一次恢复显示。
  - 提交后清空：在输入框输入 `123` 点「开始提交」，提交动作触发后输入框立即恢复为占位提示「例如：123456789」，内容已清空。
  - 提交页直达：点同页「抢码并直达拼多多」→ 成功抢码并跳转拼多多（前台 `com.xunmeng.pinduoduo/.activity.NewPageActivity`）。
  - 界面截图见 `docs/shot-home.png`（日志展开）与 `docs/shot-log-hidden.png`（日志隐藏）。
- **v1.3.0 真机回归**（同一台 Redmi / HyperOS，Android 17）：
  - `aapt2 dump badging`：versionCode 4 / versionName 1.3.0；`apksigner verify`：v2 签名通过，证书 SHA-256 同上；APK 大小 4,677,825 字节，SHA-256 `0D284A2AAB5EC697251C5F40EA29BD851DB00C6F7727C414A8865EE3FF311A85`。
  - 提交页按钮：`btnSubmit` `[96,1258][480,1402]`、`btnClearCodes` `[498,1258][643,1402]`、`btnDirectPdd` `[661,1258][1103,1402]` 处于同一行；`btnDirectPdd` 文案「🚀抢码直达」，蓝色圆角、白字（见 `docs/shot-home.png`）。
  - 日志隐藏反馈（失败）：隐藏日志后提交非法码 `123`，捕获到小弹窗「✗ 提交失败：非法码 123」；再提交已达上限的码，捕获到「✗ 提交失败：123456789 — 该邀请码今日提交次数已达上限（最多2次）」（见 `docs/shot-log-hidden.png`）。
  - 日志隐藏反馈（抢码成功）：隐藏日志后在「抢码」页点「抢码并直达拼多多」，捕获到小弹窗「✓ 抢到 351657991，正在直达拼多多」，并成功跳转拼多多（前台 `com.xunmeng.pinduoduo/.activity.NewPageActivity`，见 `docs/shot-grab-jump.png`）。
  - 提交成功小弹窗与抢码失败小弹窗走同一 `notifyResult()` 通道，代码路径已核对；测试期间同一测试码 `123456789` 已达每日 2 次上限。
- **v1.4.0 真机回归**（同一台 Redmi / HyperOS，Android 17）：
  - `aapt2 dump badging`：versionCode 5 / versionName 1.4.0；`apksigner verify`：v2 签名通过，证书 SHA-256 同上；APK 大小 4,677,641 字节，SHA-256 `CAF91C3F3D965BAF2B75121F696365208BC193A8749FF0A58D10F52E2ECCAAB1`。
  - 默认隐藏日志：`am force-stop` 后冷启动 App，界面层级中 `logPanel` 不存在，标题栏按钮显示「显示日志」。
  - 按钮尺寸：`btnSubmit` 宽 508px、`btnClearCodes` 宽 145px、`btnDirectPdd` 宽 319px（原 442px，缩短约 28%）；「🚀抢码直达」文字 13sp 完整显示不截断。
- **v1.5.0 真机回归**（同一台 Redmi / HyperOS，Android 17）：
  - `aapt2 dump badging`：versionCode 6 / versionName 1.5.0；APK 大小 4,676,985 字节。
  - 顶部页签只剩 5 个：提交 `[36,514][193,658]`、队列、举报、查询、设置；「抢码」页已移除。
  - 提交卡片标题行右侧为「🚀抢码直达」`btnDirectPdd` `[853,730][1104,815]`；操作行左侧「清空」`btnClearCodes` `[96,1278][265,1422]`、右侧加长「提交」`btnSubmit` `[289,1278][1104,1422]`。
- **v1.6.0 真机回归**（同一台 Redmi / HyperOS，Android 17）：
  - `aapt2 dump badging`：versionCode 7 / versionName 1.6.0，minSdk 24，targetSdk 34；权限新增 `READ_MEDIA_IMAGES`、`READ_MEDIA_VISUAL_USER_SELECTED`、`READ_EXTERNAL_STORAGE (maxSdkVersion 32)`；`apksigner verify`：v2 签名通过，证书 SHA-256 同上；APK 大小 25,375,088 字节，SHA-256 `235094C3D2C3CD5073DC9960D87FFCE1BA03D16895914C9E445798F3A5F2A9DB`。
  - 界面：提交卡片标题行右侧绿色「自动识别」`btnAutoRecognize` `[630,730][835,815]` 在蓝色「🚀抢码直达」`btnDirectPdd` `[853,730][1104,815]` 左侧；见 `docs/shot-auto-recognize.png`。
  - 相册权限：首次点击「自动识别」弹出系统相册权限请求，授权后 `READ_MEDIA_IMAGES`、`READ_MEDIA_VISUAL_USER_SELECTED` 均为 `granted=true`。
  - 自动识别与自动提交（用户在手机上手动测试通过）：
    - 最新照片为带空格写法「348 487 712」→ 日志 `✓ 已从最新照片识别到邀请码：348487712，自动提交`，随后进入提交流程；
    - 最新照片为拼多多截图 → 日志 `✓ 已从最新照片识别到邀请码：346263723，自动提交` → `✓ 346263723 — 该码已在队列中，前面还有 60 个码，无需重复提交` → `完成：成功 1，失败 0`（识别、校验、提交整条链路走通）；
    - 本地离线 OCR 只识别 9 位数字（8 位、10 位以上数字组不误取），中文界面文案同样能被识别并送入提交。
- **v1.7.0 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease` 构建成功；`aapt2 dump badging`：`com.fudai.helper` versionCode 8 / versionName 1.7.0，minSdk 24，targetSdk 34；权限新增 `WRITE_EXTERNAL_STORAGE (maxSdkVersion 28)`；`apksigner verify`：v2 签名通过，证书 SHA-256 同上；APK 大小 25,375,992 字节，SHA-256 `7D6E30EB77CB28C6D6E86F69FFED2251FB19290068696C3BE04AF64356E7CFE3`；`adb install -r` 成功。
  - 界面（`uiautomator dump`）：标题「提交我的互助码」`[96,735][491,800]` 未截断，右侧三个按钮同处一行：橙色「📷拍照识别」`btnCameraRecognize` `[491,730][701,805]`、绿色「自动识别」`btnAutoRecognize` `[713,730][882,805]`、蓝色「🚀抢码直达」`btnDirectPdd` `[894,730][1104,805]`；见 `docs/shot-camera-recognize.png`。
  - 设置页开关：`swDeleteRecognized`（`android.widget.Switch`）初始 `checked=true`（默认开启），位于「自动识别后删除识别成功的照片」说明右侧 `[960,1473][1104,1617]`；见 `docs/shot-settings-delete-switch.png`。
  - 说明：拍照识别、识别后删除（含 Android 11+ 系统删除确认框）与日志展开时的提交成功 Toast 需在真机上用实际照片/有效互助码操作验证；本版已完成构建、签名、安装与界面/默认状态核对。

- **v1.8.0 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease` 构建成功；`aapt2 dump badging`：`com.fudai.helper` versionCode 9 / versionName 1.8.0；`apksigner verify`：v2 签名通过，证书 SHA-256 同上；APK 大小 25,376,384 字节，SHA-256 `EE8207697063599630817111B0A95D0631920F071202DCD1DEA2AB50C8B1F44F`；`adb install -r` 成功。
  - 界面（`uiautomator dump`）：提交页底部出现红色「干坏事」`btnBadThing` `[96,2243][1104,2387]`；飞行模式按钮文案为「✈️重置」`btnAirplaneToggle` `[612,1795][1104,1939]`（见 `docs/shot-v1.8.0.png`）；设置页出现「「干坏事」领取数量（条）」`etBadCount` `[96,1758][1104,1886]`，默认值 `20`。
  - 说明：本版已完成构建、签名、安装与界面/默认值核对；飞行模式重置与干坏事按钮的实际执行需在开启无障碍/实际网络下验证。

- **v1.9.2 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease --offline` 构建成功（EXIT=0）；`aapt2 dump badging`：`com.fudai.helper` versionCode 12 / versionName 1.9.2，minSdk 24，targetSdk 34；`apksigner verify --print-certs`：v2 签名通过，证书 SHA-256 `d04b0985e47775028e626e5ac0564016d283a57184145313b62a0fbc4a7fb993`；APK 大小 25,376,404 字节，SHA-256 `7AE8A0874B438F2F65262625731AFF1A77DDBE8C00DD69052AD296A1023827B3`；已复制到 `dist/FudaiHelper-v1.9.2.apk`。
  - 说明：构建时手机（565676f7）已断开连接，本版未重新安装/未做真机实测；截图 `docs/shot-v1.9.0.png` 为 v1.9.0 界面，v1.9.2 界面布局与之一致（仅提交页提示文案补充「干坏事数量 20 条」）。

- **v1.9.4 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease --offline` 构建成功（EXIT=0）；`aapt2 dump badging`：`com.fudai.helper` versionCode 14 / versionName 1.9.4；`apksigner verify --print-certs`：v2 签名通过，证书 SHA-256 `d04b0985e47775028e626e5ac0564016d283a57184145313b62a0fbc4a7fb993`；APK 大小 25,377,844 字节，SHA-256 `4DF62C48FA7BA0F5C848DB4866138E11F84539032D6A34C1A30C8F9A04BBDBD4`；已复制到 `dist/FudaiHelper-v1.9.4.apk`；`adb install -r` 成功。
  - 真机核对（`uiautomator dump` / 截图）：日志开关悬浮在屏幕右下角 `btnToggleLog` `[923,2391][1152,2488]`；点开后日志浮层 `[48,1834][1152,2548]`（左右各 16dp，与上方卡片对齐，四角 18dp 圆角，见 `docs/shot-v1.9.4-log.png`），上方内容区自动收进、不重叠；提交页输入框占位文案为「请输入数字」；「干坏事×1」一次执行连续消耗 5 条码（日志进度 1/5…5/5）；点浮层外空白处或再点按钮可收起日志，按钮文案恢复「显示日志」。
  - 说明：v1.9.3 的「设置 → 在提交页显示 WLAN / 飞行模式功能」开关布局已包含在本版；日志浮层展开 200ms / 收起 150ms 缩放+淡入淡出动效。

- **v1.9.8 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease --offline` 构建成功（EXIT=0）；`aapt2 dump badging`：`com.fudai.helper` versionCode 18 / versionName 1.9.8，minSdk 24，targetSdk 34；`apksigner verify --print-certs`：v2 签名通过，证书 SHA-256 `d04b0985e47775028e626e5ac0564016d283a57184145313b62a0fbc4a7fb993`；APK 大小 25,378,132 字节，SHA-256 `55B9682AA5EDB70B9CA8088D223C5DB30E5DA5F417425DE4F36CB9E7B3510A80`；已复制到 `dist/FudaiHelper-v1.9.8.apk`；`adb install -r` 成功。
  - 识屏引导：重装后系统清空无障碍设置，冷启动 App 弹出「开启「识屏」悬浮球」引导框（标题/正文/「去开启」「稍后」按钮经 uiautomator dump 确认）；开启无障碍（`enabled_accessibility_services=com.fudai.helper/com.fudai.helper.NetworkToggleService`）后 `dumpsys accessibility` 显示 Bound services「汐汐工具」（capabilities=161）。
  - 悬浮球：`dumpsys window windows` 显示 `com.fudai.helper` 的 `ty=ACCESSIBILITY_OVERLAY` 窗口；在拼多多、微信、桌面等界面都能看到并可拖动红色「识屏」圆球（截图 `docs/shot-v1.9.8.png`）。
  - 识屏识别（用户真机操作 + adb 测试）：拼多多邀请码弹窗「344 225 850」→ 日志 `✓ 识别到 9 位码 344225850，开始自动提交…` → 服务端返回已达上限 → 提示「识别344225850成功，提交失败：…」；另一码 `348487712` → `✓ 348487712 — 提交成功，已为您加入队列！` → 提示「识别348487712成功，已提交」（用户实测通过）；工具首页无 9 位码时点圆球 → 系统 Toast「识别失败」（`docs/shot-screen-ball-fail.png`）。
  - 跨 App 提示条（v1.9.8 修复）：新增自绘悬浮提示条后，在桌面（com.miui.home，非工具 App）点圆球，1.5 秒后截图可见深色圆角提示条「识别失败」位于屏幕下方（`docs/shot-screen-ball-overlay.png`），3 秒后第二张截图已消失，证明结果通知能在其他 App 界面显示；位置由屏幕正中改为「底部往上 150dp」。
  - 说明：v1.9.5（日志浮层恢复悬浮式、不挤压内容）已构建安装验证；v1.9.6 / v1.9.7 为识屏中间版本，v1.9.8 为最终交付版本。

- **v1.13.0 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease --offline` 构建成功；`aapt2 dump badging`：versionCode 22 / versionName 1.13.0；APK 25,396,348 字节，SHA-256 `D8CAA6A864E7BB3B4C42DC42010D18FE3A07E9BA6C20287C8E488CF943E36CE6`；已复制到 `dist/FudaiHelper-v1.13.0.apk`，`adb install -r` 成功（真机 565676f7）。
  - 精简加速生效点：识屏提交最后一个码后不再空等 1.5~3 秒间隔；OCR 输入长边限 1600px 等比缩小；录屏帧存帧前缩小（持续内存约 8MB→2MB）且取帧转移所有权免二次全屏拷贝、帧间隔 80→120ms；OCR 预热并发去重只触发一次。

- **v1.12.0 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease --offline` 构建成功；`aapt2 dump badging`：versionCode 21 / versionName 1.12.0；APK 25,396,348 字节，SHA-256 `A100755D180D99ABC028DA571E4B0562C18F0DD8431CF94FAA50CDCD0407AFCF`；已复制到 `dist/FudaiHelper-v1.13.0.apk`，`adb install -r` 成功，冷启动后触发默认方案的录屏授权系统弹窗（预期行为）。
  - 三按钮面板、拖动逻辑与回调入口通过源码与编译静态确认；按钮实际点击（尤其退出）需真机手动确认。

- **v1.11.0 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease --offline` 构建成功（EXIT=0）；`aapt2 dump badging`：versionCode 20 / versionName 1.11.0；`apksigner verify`：v2 签名通过，证书 SHA-256 `d04b0985e47775028e626e5ac0564016d283a57184145313b62a0fbc4a7fb993`；APK 25,396,348 字节，SHA-256 `CC3173EFFB685655443E4649E7D65FD4CBFF73F7FB22CDA2461607A20F2E6A99`；已复制到 `dist/FudaiHelper-v1.13.0.apk`，`adb install -r` 成功，冷启动后 App 前台正常。
  - 界面：默认识屏方案、默认开关与文案已通过资源/代码与构建静态确认；首次启动的悬浮窗授权录屏弹窗需真机手动操作确认。

- **v1.10.0 验证记录**（同一台 Redmi / HyperOS，Android 17）：
  - `gradle assembleRelease --offline` 构建成功（EXIT=0）；`aapt2 dump badging`：`com.fudai.helper` versionCode 19 / versionName 1.10.0，minSdk 24，targetSdk 34；新增权限 `SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_MEDIA_PROJECTION`、`POST_NOTIFICATIONS`；`apksigner verify --print-certs`：v2 签名通过，证书 SHA-256 `d04b0985e47775028e626e5ac0564016d283a57184145313b62a0fbc4a7fb993`；APK 大小 25,396,296 字节，SHA-256 `B62EB55864BBD3EABFE1CD6F3268783F8466BB78F1BC66DE360414F9C2986327`；已复制到 `dist/FudaiHelper-v1.10.0.apk`；`adb install -r` 成功（装完后 HyperOS 照例清空无障碍授权，需在 App 引导下重新开启）。
  - 界面：安装后打开设置页时手机上正有其他操作，未完成设置页新控件的自动化界面核对；新控件（方案单选、状态文字、启动按钮、提示时长输入框）与默认值已通过代码与构建静态确认（方案一默认选中、提示时长默认 3.2 秒、方案二按钮仅方案二显示）。
  - 说明：方案二的悬浮窗授权 → 系统录屏授权 → 前台服务取帧 → 点击圆球识别并提交、以及修改提示时长后的实际停留时间，需在真机上手动操作验证（授权弹窗无法在自动化里代点或需用户在场确认）。

## 八、注意事项

1. 桌面版是命令行脚本，安卓版把它的 5 个核心功能 + 封号检测 + 代理池 + 参数设置全部搬进了图形界面，行为逻辑与桌面版保持一致；桌面版随机等待时长、重试次数等默认值与桌面版相同。
2. 封号按**出口 IP**计算，开启飞行模式/换网络可更换出口；开启代理后程序会让请求走代理。
3. 「提交」与「检查是否被封」都会访问目标站提交接口：检测时桌面版也是用 `add` 提交一个 `0` 号测试值来判断是否被封，安卓版沿用同样做法；对目标站的影响与桌面版相同。
4. 文字识别（ML Kit 中文 OCR）在手机本地离线完成，相册照片与识屏截取的屏幕图像只在本机处理、不上传；应用不收集其他本地隐私数据、无统计 SDK；网络请求只发往桌面版相同的目标站（`bz.5138zhuan.com`）或你填写的代理。
5. 相册权限只用于读取最新一张照片做 OCR；Android 14 若只授权「选择照片」中的部分图片，之后新截的图可能不在授权范围内读不到，建议选择「允许访问所有照片」。照片里的 9 位码需清晰可见；带空格、短横线分隔也能识别。
6. 无障碍服务「汐汐工具」用于两件事：① 展开系统控制中心并点击 WLAN / 飞行模式磁贴（只在 `com.android.systemui` 窗口里查找这两个磁贴）；② 识屏方案一：显示可拖动的「识屏」悬浮球与结果提示条、截取当前屏幕（Android 11+ `takeScreenshot`）并在本机离线 OCR 识别 9 位数字码后提交。识屏默认方案为方案二（悬浮窗 + MediaProjection 录屏授权）：在「设置」→「识屏实现方案」切换，需授予悬浮窗权限并同意系统录屏授权（Android 13+ 还可能请求通知权限用于前台服务通知），录屏识屏以 mediaProjection 前台服务运行，截图由 VirtualDisplay + ImageReader 取帧完成；方案二只替代识屏，不替代 WLAN / 飞行模式的无障碍磁贴点击；录屏会话重启 App 后失效需重新授权。可随时在系统无障碍设置里关闭，关闭后其他功能不受影响，仅网络开关按钮与识屏（方案一）不可用；MIUI/HyperOS 在重装或强行停止 App 后可能需要重新开启无障碍（重开 App 时会弹引导框）。
7. 智能直达的拼多多搜索链接与网页版完全一致，复制互助码也沿用网页版逻辑；部分拼多多版本可能直接进入活动页或仅在搜索框带入关键词，属拼多多端行为。
8. 隐藏日志时，提交/抢码结果反馈为系统 Toast 小弹窗（约 2 秒），提交成功（含成功部分码）始终会弹出；识屏结果则使用自绘的深色悬浮提示条（屏幕下方居中、底部往上 150dp，默认停留约 3.2 秒，可在「设置」→「识屏结果提示时长（秒）」自定义 0.5~60 秒，两种识屏方案共用），在拼多多、微信等别的 App 界面上也能看到（系统 Toast 在小米/HyperOS 上常被后台限制为只在工具 App 内可见）。完整过程请展开日志查看。
9. 「识别后删除照片」开启时：Android 11+ 删除其他应用保存的相册照片会弹出系统确认框，点「允许」才会删除，点取消则保留；删除只针对「自动识别」读到的那张相册照片。「📷拍照识别」拍的照片只是 `cache/camera/` 下的临时文件，不进相册、识别后立即删除，与这个开关无关。
10. 「干坏事×1」每次用 `onekey` 领取码接口连领并消耗最多 5 条码（不需要无障碍、不重置网络）；「干坏事×N」每点一次连续消耗 N 条（默认 20、最多 100），每消耗 5 个自动用「✈️重置」（飞行模式 开→关）重置一次网络后继续，因此需要先开启无障碍服务；两者都不会把码跳转拼多多使用。
11. 识屏方案二（默认）无系统版本下限，方案一（无障碍识屏）要求 Android 11 及以上系统；部分禁止截屏的页面（如支付/隐私页面）截屏会失败并提示「识别失败」。识屏方案一依赖无障碍服务开启；方案二依赖悬浮窗权限与系统录屏授权；在「设置」→「显示「识屏」悬浮球」可关闭/开启悬浮球（默认开启），在「设置」→「识屏实现方案」可随时在两种方案间切换。

## 九、源码与二次开发（任何人可下载修改）

本仓库以 **MIT 许可证** 开源（`LICENSE`）：任何人都可以自由下载、修改、重新构建和再发布，无需额外授权。

- 仓库地址：<https://github.com/Emirie923/fudai-helper-android>
- 下载源码：打开仓库页面点绿色「Code」→「Download ZIP」；或 `git clone https://github.com/Emirie923/fudai-helper-android.git`；也可在 [v1.13.0 Release](https://github.com/Emirie923/fudai-helper-android/releases/tag/v1.13.0) 页面下载自动打包的 `Source code (zip / tar.gz)`
- 项目为原生 Android（Java / Gradle 8.7 / AGP 8.x），已附带 Gradle Wrapper：
  - Windows：双击 `gradlew.bat`，或命令行 `gradlew.bat assembleRelease`
  - macOS / Linux：`chmod +x gradlew && ./gradlew assembleRelease`
  - 产物：`app/build/outputs/apk/release/app-release.apk`
  - 需要 JDK 17、Android SDK（compileSdk 34）。脚本会联网下载依赖和 Gradle 8.7；离线构建需自行配置缓存。
- 签名说明：仓库**不含签名私钥**（`keystore/` 已在 `.gitignore` 排除）。直接用 Wrapper 构建时会自动回退到 Android 默认的 debug 签名，可正常安装使用（与 GitHub Release 上用正式签名发布的 APK 签名不同，二者互相覆盖安装时可能需要先卸载）。要用自己的正式签名：生成 `.jks` 放到 `keystore/fudai.jks`，并在 `local.properties` 中配置 `release.storePassword`、`release.keyAlias`、`release.keyPassword`（见 `app/build.gradle` 注释）。
- 主要源码：`app/src/main/java/com/fudai/helper/` 下 7 个 Java 文件；界面在 `app/src/main/res/`；网络接口与常量在 `HelperApi.java`。
- 修改后如需发布：可 fork 仓库后自行建 Release，或提交 Pull Request。

## 十、更新记录

- **v1.13.0**：整体精简加速（不改功能与界面）：① 识屏/提交流程最后一个码完成后不再空等 1.5~3 秒提交间隔，反馈更快；② ML Kit OCR 输入长边超过 1600px 时等比缩小，识别耗时明显下降；③ 录屏识屏存帧前先缩小（持续内存约 8MB→2MB）、点击取帧改为所有权转移不再整屏复制、帧采集间隔 80→120ms；④ OCR 模型预热并发去重，避免多个服务重复预热。
- **v1.12.0**：悬浮窗从单个「识屏」圆球升级为可拖动的三按钮面板——红色「识屏」、蓝色「抢码」（复用主界面「🚀抢码直达」：抢码 → 复制 → 跳转拼多多）、黑色「退出」（关闭 App 界面与后台服务并结束进程，下次打开自动恢复面板）；点面板拖动整体移动，点单个按钮触发对应功能。
- **v1.11.0**：① 识屏默认方案改为「方案二：悬浮窗 + 录屏授权（MediaProjection）」——首次启动只请求悬浮窗权限与系统录屏授权，不再弹无障碍授权弹窗；偏好键改为 `screen_capture_mode_v2`，老用户升级后同样默认方案二。② 无障碍服务在系统无障碍列表里显示的名称由「网络开关助手」改为「汐汐工具」。③ 识屏遇到提交频率限制不再长时间等待冷却：改为 fail-fast 立即提示「识别X成功，提交被限频：<原因>」，不会再让人干等 62 秒；同时在 OCR 结束后立刻显示「识别到X，正在提交…」的中间进度。④ 识屏提速：中文 OCR 识别器全局复用并后台预热（不再每次创建/关闭模型）、点击后只隐藏旧提示条而保留悬浮球、取新鲜帧代替固定等 220ms、结果提示条可即时显示进度；识别任务改为单线程队列执行避免并发冲突。
- **v1.10.0**：识屏新增可自由切换的第二种实现方案——「悬浮窗 + MediaProjection 录屏授权」：设置页新增「识屏实现方案（可随时切换）」单选（方案一：无障碍识屏，默认；方案二：悬浮窗 + 录屏授权），方案二通过悬浮窗权限 + 系统录屏授权以后台媒体投影前台服务（VirtualDisplay + ImageReader）取帧，同样提供可拖动红色「识屏」圆球与结果悬浮提示条；两套方案互斥，切换自动停用另一套；设置页新增「识屏结果提示时长（秒）」输入框（默认 3.2，范围 0.5~60 秒，保存后生效，两种方案共用）；新增权限 SYSTEM_ALERT_WINDOW、FOREGROUND_SERVICE、FOREGROUND_SERVICE_MEDIA_PROJECTION、POST_NOTIFICATIONS；新增 ScreenUiKit、ScreenOcrTask、ScreenProjectionService 三个类，NetworkToggleService 的识屏逻辑改为委托它们，原有网络开关与识屏功能保持不变。
- **v1.9.8**：① 识屏结果通知改为自绘悬浮提示条（无障碍悬浮层），在拼多多、微信、桌面等任何 App 界面上都能看到识别结果（解决系统 Toast 只在工具 App 界面显示的问题），位置下移到屏幕下方（底部往上 150dp 居中），约 3.2 秒自动消失；② 识屏提示文案定为：成功「识别XXXXXXXXX成功，已提交」、失败「识别失败」、提交被拒「识别XXXXXXXXX成功，提交失败：<原因>」；③ 识屏默认开启：启动 App 若识屏开关为开而无障碍未开启，弹一次「开启「识屏」悬浮球」引导框；④ 启动日志文案「检查是否被封」改为「状态检测」。
- **v1.9.7**：识屏 OCR 提取增加两种兜底（同一 TextBlock 内多行拼接、整段文本去换行后再提取 9 位数字），修复拼多多弹窗「344 225 850」分行显示时识别不到的问题；未识别时在日志中输出屏幕 OCR 原文便于排查。
- **v1.9.6**：新增「识屏」功能：开启无障碍服务后屏幕右侧显示红色可拖动「识屏」悬浮球（设置页「显示「识屏」悬浮球」开关可关闭，默认开启）；点击悬浮球截取当前屏幕（Android 11+），ML Kit 本地 OCR 提取 9 位数字码并自动提交；无障碍配置增加 `canTakeScreenshot`，使用 `TYPE_ACCESSIBILITY_OVERLAY` 悬浮球；无障碍配置描述文字改为同时涵盖网络开关与识屏。
- **v1.9.5**：日志浮层恢复为悬浮叠在页面上方（不挤压/收进上方内容区），位置仍在右下角「显示日志/隐藏日志」按钮正上方、左右与页面卡片对齐（各 16dp）、四角 18dp 圆角，以按钮位置为原点缩放淡入/淡出；保留默认隐藏日志与输入法不顶起。
- **v1.9.4**：① 「干坏事×1」改为一次连领并消耗最多 5 条码（不需要无障碍、不重置网络）；② 日志开关移到屏幕右下角悬浮，「显示日志」点开后深色日志浮层出现在开关正上方，左右与页面卡片对齐（各 16dp）、展开时上方内容区自动收进、顶部不遮挡其他组件，以开关为原点缩放展开/收起；日志框四角统一为 18dp 圆角；③ 提交页输入框占位文案改为「请输入数字」；④ 代码整理：移除旧日志面板引用、补全浮层销毁/边距还原等处理。
- **v1.9.3**：① 设置页新增「在提交页显示 WLAN / 飞行模式功能」开关（默认开启，关闭后提交页隐藏网络状态区和 WLAN/✈️重置按钮，拨动即保存）；② 顶部「干坏事」拆成「干坏事×1」（单次领取并消耗 1 条，不需要无障碍）和「干坏事×N」（连续消耗 N 条，每 5 条自动重置网络，需要无障碍）两个小按钮，竖直排列在「状态检测」正下方靠右（v1.9.4 起「干坏事×1」一次消耗 5 条）。
- **v1.9.2**：修正对「每分钟只会消耗五个」的理解——这是领取码（onekey）接口的限流，不是消耗参数；「干坏事」改回使用领取码接口（与抢码同款）逐条领取并消耗，每消耗 5 个自动用「✈️重置」（飞行模式 开→关）重置网络后继续领取；移除实测无效的「跳转 / mark_used」消耗方案；原有顶部小按钮、状态检测文案、数量设置 1~100（默认 20）不变。
- **v1.9.1**：尝试改用 `mark_used` 标记消费（实测对该站无效，已在 v1.9.2 移除）。
- **v1.9.0**：① 「干坏事」改成顶部「状态检测」按钮正下方靠右的一个小按钮（「检查是否被封」文案改为「状态检测」），提交页底部的大按钮已移除；② 「干坏事」的消耗方式改为与网页版「跳转」按钮相同的 `mark_used` 接口逐个标记队列最前面的未使用码（不跳转拼多多），并且每消耗 5 个自动执行一次「✈️重置」（飞行模式 开→关）重置网络后继续消耗；遇封禁/限频也会自动重置网络重试；需开启无障碍服务；设置页数量仍为 1~100，默认 20。
- **v1.8.0**：① 飞行模式按钮改为「✈️重置」：点一次开启飞行模式，再点一次关闭（切换一次飞行模式重置网络）；② 提交页底部新增红色「干坏事」按钮：从队列最前面连续领取码并消耗掉（只领不用、不跳转拼多多），默认每次 20 条，可在「设置」→「「干坏事」领取数量（条）」修改（1~100）。
- **v1.7.0**：① 提交成功现在无论日志面板是否展开都会弹 Toast 提示（含「提交完成：成功 X，失败 Y」）；② 「自动识别」左侧新增橙色「📷拍照识别」按钮：调用系统相机拍照 → 离线 OCR 识别 9 位码 → 自动提交，临时照片只存缓存、识别后即删，不需要相册权限；③ 「设置」页新增开关「自动识别后删除识别成功的照片」（默认开启，拨动即保存）：自动识别成功后删除相册里那张照片，并在识别成功的通知文本后附删除结果（已删除 / 请在弹窗中确认删除 / 未删除原因），Android 11+ 通过系统删除确认框完成。
- **v1.6.0**：提交卡片标题行右侧（「🚀抢码直达」左边）新增绿色「自动识别」按钮：读取相册最新照片、ML Kit 中文 OCR 离线识别、提取 9 位数字邀请码并自动提交（支持空格分隔写法）；新增相册权限申请；副标题与提示文案同步更新；APK 因内置 OCR 模型增至约 25.4 MB。
- **v1.5.0**：移除顶部「抢码」页签；操作行改为「清空」+ 加长红色「提交」；「🚀抢码直达」上移至「提交我的互助码」标题行右侧，与「自动识别」并排。
- **v1.4.0**：「开始提交」按钮加长、「🚀抢码直达」按钮缩短（同一行权重 1.6 : 1，直达文字 13sp），启动 App 默认隐藏日志面板。
- **v1.3.0**：提交页「开始提交」「清空」「🚀抢码直达」三按钮合并在同一行，抢码直达改为蓝色小按钮；日志隐藏时提交成功/失败、抢码成功/失败（含原因）均会弹出短暂 Toast 小弹窗反馈。
- **v1.2.0**：提交页点「开始提交」后自动清空输入框；提交页新增「抢码并直达拼多多」快捷按钮；标题栏右上角新增「隐藏日志 / 显示日志」小按钮。
- **v1.1.0**：新增智能直达（抢码后自动复制并跳拼多多）、提交页 WLAN / 飞行模式一键开关（无障碍服务）、输入法弹出时日志面板固定不被顶起。
- **v1.0.0**：首版，完整移植桌面版提交、抢码、队列、举报、查询、封号检测、代理池与参数设置。
