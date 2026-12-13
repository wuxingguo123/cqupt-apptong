<img src="assets/icon.svg" width="64" height="64" alt="重邮APP通图标">

# 重邮APP通

| Android 2.0 下载 | 一卡通功能 | 版本说明 |
| --- | --- | --- |
| [HTTP 完整版 APK](https://github.com/wuxingguo123/cqupt-apptong/releases/download/v2.0-http/AppTong-2.0-HTTP.apk) | 含在线登录、余额、流水和水控，仅供本人测试 | [完整版校验值](https://github.com/wuxingguo123/cqupt-apptong/releases/tag/v2.0-http) |
| [标准版 APK](https://github.com/wuxingguo123/cqupt-apptong/releases/download/v2.0/AppTong-2.0.apk) | 离线账单导入和设备管理 | [标准版校验值](https://github.com/wuxingguo123/cqupt-apptong/releases/tag/v2.0) |

请在手机浏览器登录有仓库访问权限的 GitHub 账号后下载。两个安装包均要求 Android 8.0 或更高版本，使用相同包名和本机测试证书，会相互覆盖。**完整版包含可提取的网关配置，请勿转发或公开仓库。** 一卡通网关使用 HTTP，未验证真实登录与交易。详见[一卡通说明](#重邮一卡通)。

面向重庆邮电大学学生的非官方 Android 客户端。首页合并课表、考勤、作业和运动进度，也可以查学分、预约图书馆座位、导入一卡通账单和管理充电订单。

当前版本为 **Android 2.0 · Kotlin · Android 8.0+**。应用直接访问各平台，无需部署项目后端。下表按客户端实际请求整理，方便从功能找到接口和源码。接口可用性取决于校园网络、账号权限和平台版本。

| 功能 | 会话与网络 | 调用入口 |
| --- | --- | --- |
| [统一认证、课表和学分](#教务在线) | 学校 CAS、教务 Cookie | [Network.kt](android/src/main/kotlin/Network.kt) · [Schedule.kt](android/src/main/kotlin/Schedule.kt) · [Credits.kt](android/src/main/kotlin/Credits.kt) |
| [学在重邮](#学在重邮) | CAS、LMS 会话，部分请求走 HTTP | [Learning.kt](android/src/main/kotlin/Learning.kt) · [Attendance.kt](android/src/main/kotlin/Attendance.kt) · [SchoolCheckIn.kt](android/src/main/kotlin/SchoolCheckIn.kt) |
| [学习通](#学习通) | 官方登录页 Cookie | [Chaoxing.kt](android/src/main/kotlin/Chaoxing.kt) |
| [雨课堂](#雨课堂) | 微信扫码、Cookie、WebSocket | [Rain.kt](android/src/main/kotlin/Rain.kt) · [Assistant.kt](android/src/main/kotlin/Assistant.kt) |
| [图书馆](#图书馆预约) | CAS 换取图书馆令牌 | [Library.kt](android/src/main/kotlin/Library.kt) |
| [智慧体育](#智慧体育) | CAS 换取体育令牌，校内 HTTP | [Sports.kt](android/src/main/kotlin/Sports.kt) |
| [小源电](#小源电) | 设备状态可直接查，交易需个人令牌 | [Power.kt](android/src/main/kotlin/Power.kt) |
| [重邮一卡通](#重邮一卡通) | 仓库默认仅提供离线功能 | [CampusCard.kt](android/src/main/kotlin/CampusCard.kt) · [CardGateway.kt](android/src/main/kotlin/CardGateway.kt) |
| [AI 服务](#ai-服务) | 用户选择的服务商和 API 密钥 | [Assistant.kt](android/src/main/kotlin/Assistant.kt) |

**阅读约定**　各节给出服务地址或路径前缀，表中路径接在前缀后面。`{id}` 等表示运行时取得的值。未重复标注方法的路径沿用前一个方法。涉及签到、提交、预约或扣费的请求会改变平台记录，结果不明时请先在官方平台核对。

## 教务在线

学校统一认证使用 `https://ids.cqupt.edu.cn/authserver/login`。客户端先用 `GET` 获取登录表单，需要登录时再向校验过的 HTTPS 地址 `POST` 表单。教务和学在重邮使用各自的会话，图书馆和智慧体育分别用服务票据换取令牌。

教务站点为 `https://jwzx.cqupt.edu.cn`。校历和专业目录返回 JSON，多数个人查询返回 HTML，客户端解析表格后在本机计算进度。

| 请求 | 主要输入和用途 |
| --- | --- |
| GET `/xiaoliData.php` | 读取 `current` 和 `xqData`，确定学期、第一周和结束日期 |
| GET `/tysfrz/navication.php?id={入口}` | `stuKb` 读取课表和选课，`stuKsap` 读取考试，`stuCj` 读取成绩总表 |
| GET `/student/xj.php`、`/student/chengjiPyfaDz.php`、`/student/chengjiQm.php` | 分别读取学籍、个人培养方案对照、期末成绩 |
| GET `/pyfa2024/data/json_getReaderZyList.php`、`/pyfa2024/showpyfa.php?pId={id}` | 匹配专业、年级和修订版，再读取对应方案 |
| GET `/pyfa2024/showMy.php`、`/pyfa2024/showSzjy.php` | 核对美育和素质教育课程池 |

学分统计会区分已获得、预计获得和待确认项目。最终以学校毕业审核为准。

## 学在重邮

从 `http://lms.tc.cqupt.edu.cn/login` 进入统一认证。下表以同站的 `/api` 为前缀。常规查询和作业请求可能使用 HTTP，当前签到、提交签到及其身份复核使用 HTTPS。课程和作业按 `page`、`page_size` 分页，每页 10 条。

| 请求 | 主要输入和用途 |
| --- | --- |
| GET `/profile`、`/my-semesters`、`/my-courses` | 确认本人身份，从 `is_active` 学期筛选课程，课程条件放在 `conditions` 中 |
| GET `/todos`、`/courses/{courseId}/homework-activities` | 合并 `todo_list` 与课程作业，同一课程、类型和活动只展示一次 |
| GET `/activities/{id}`、`/activities/{id}/{owner}/submission_list` | 作业要求和提交记录。`{owner}` 为 `students/{userId}` 或 `groups/{groupId}` |
| POST `/uploads` | 用文件名和大小登记附件，取得上传目标。按平台返回的方式执行 PUT 或表单 POST |
| GET `/uptoken?key={key}`、POST `/uploads/{id}/callback` | 表单上传按需取得授权，原始文件 PUT 成功后回调 |
| POST `/course/activities/{id}/submissions` | 确认后提交 `comment`、`uploads` 等字段，`is_draft=false`。收到 HTTP 201 才显示成功 |
| GET `/radar/rollcalls?api_version=1.1.0`、`/course/{courseId}/student/{userId}/rollcalls` | 分别读取当前签到和本人课程历史 |
| PUT `/rollcall/{id}/answer_number_rollcall`、`/rollcall/{id}/answer_qr_rollcall`、`/rollcall/{id}/answer` | 对应数字、二维码、现场定位签到。本人确认后携带设备标识提交一次，再读取当前状态 |

例如，核对作业是否交成功时，先从活动详情判断个人或小组归属，再查对应的 `submission_list`。附件上传成功只说明文件已传到平台。详见[签到和位置权限](android/README.md#课程签到)。

## 学习通

客户端在 `passport2.chaoxing.com` 的官方页面登录，后续请求使用 WebView 的登录会话。作业作答和签到在官方页面或客户端完成。

| HTTPS 请求 | 用途 |
| --- | --- |
| GET `passport2.chaoxing.com/login` | 建立登录会话 |
| GET `mooc1-api.chaoxing.com/mycourse/backclazzdata?view=json` | 读取课程、班级和开课时间 |
| GET `mooc1-api.chaoxing.com/work/stu-work` | 解析 HTML 中的待交作业、时间和官方入口 |
| GET `mobilelearn.chaoxing.com/v2/apis/active/student/activelist` | 用 `courseId` 和 `classId` 查询活动，补充作业和考勤信息 |
| GET `mobilelearn.chaoxing.com/v2/apis/sign/getAttendInfo` | 按 `activeId` 读取本人出勤详情 |

## 雨课堂

按账号选择 `changjiang.yuketang.cn`、`pro.yuketang.cn`、`huanghe.yuketang.cn` 或 `www.yuketang.cn`。普通请求走 HTTPS，实时事件走 WSS。

| 请求 | 用途 |
| --- | --- |
| WSS `/wsapp/` | 登录时接收微信二维码及扫码结果，课堂连接建立后接收课堂事件 |
| POST `/pc/web_login` | 扫码确认后换取会话 Cookie |
| GET `/api/v3/user/basic-info`、`/v/course_meta/user_info` | 获取账号信息，打开官方作业页前准备网页会话 |
| GET `/v2/api/web/courses/list?identity=2`、`/v2/api/web/logs/learn/{id}` | 读取学生课程及分页学习活动 |
| GET `/c27/online_courseware/schedule/course/progress/`、`/mooc-api/v1/lms/exercise/get_exercise_list/{exerciseId}/`、`/v/exam/cover` | 核对课件进度、练习和考试状态。练习路径可追加 `{sku}/` |
| GET `/api/v3/classroom/on-lesson-upcoming-exam` | 开启监听后每分钟检查正在上课的课堂 |
| POST `/api/v3/lesson/checkin` | 进入监听的课堂时发起签到并取得课堂连接凭据 |
| GET `/api/v3/lesson/presentation/fetch` | 按 `presentation_id` 读取课件和题目 |
| POST `/api/v3/lesson/problem/answer` | 启用自动答题后提交识别出的答案 |

**「监听课堂并签到」和「AI 自动答题」默认关闭。** 前者会实际签到，后者会向所选模型发送题目并可能提交答案。请遵守课堂和平台规定。

## 图书馆预约

接口前缀为 `https://zw.cqupt.edu.cn/api`。客户端使用图书馆自己的 Bearer 令牌。地图布局可缓存，确认预约前会重新查询所选时段的座位。

| 请求 | 主要输入和用途 |
| --- | --- |
| GET `/auth/cas/callback?client=mobile` → POST `/auth/cas/exchange` | 跟随学校认证回调，将一次性 `code` 换成 `data.token` |
| GET `/user/profile`、`/system-config/public-rules` | 查询考研座位资格、提前预约天数和时长上限 |
| GET `/venues`、`/venues/{id}/regions`、`/seats/region/{id}` | 查询场馆、区域和座位。普通预约传 `date`、`start_time`、`end_time`，周期查询传 `for_cycle=true` |
| GET `/seats/search`、`/favorites`、`/favorites/check` | 关键词搜索、读取收藏、按 `seatId` 检查收藏 |
| POST `/favorites`、DELETE `/favorites/{id}` | 按座位和场馆添加收藏，按收藏记录编号删除 |
| GET `/reservations/current`、`/reservations/history` | 合并当前和历史预约 |
| POST `/reservations`、`/reservations/{id}/temporary-leave`、`/reservations/{id}/cancel` | 预约指定日期和时段的座位、登记暂离、取消预约 |
| GET `/kaoyan/cycles/options`、`/kaoyan/cycles/my`、`/reservations/cycle/{id}/daily` | 查询周期规则、个人周期和每日记录 |
| POST `/kaoyan/cycles`、`/kaoyan/cycles/{id}/renew`、`/kaoyan/cycles/{id}/cancel` | 传起止日期、每日时段和座位创建周期，或续约、取消 |

底图单独从同站的 `/uploads/floors/` 或 `/uploads/backgrounds/` 下载。会话失效后需刷新，写入结果不确定时先查预约记录。

## 智慧体育

体育服务使用校内 HTTP，接口前缀为 `/api`，主机见 [Sports.kt](android/src/main/kotlin/Sports.kt)。学期相关请求使用 `YEAR-TERM` 请求头。普通 JSON 响应检查业务码 `10200`，附件列表、上传和删除另有返回格式。

| 请求 | 用途 |
| --- | --- |
| POST `/oauth/fs/sys/login` | 使用 CAS 票据换取 `access_token`，后续请求带 Bearer 令牌 |
| GET `/fbp/yearTerm/listAll`、`/sunlight/mobile/statistics` | 读取学期选项和首页运动进度 |
| GET `/sunlight/mobile/sportsResult/list`、`/sunlight/mobile/sportsResult/{id}` | 按 `yearTerm` 查询跑步记录及原始详情 |
| GET `/sunlight/mobile/appeal/listAll`、`/fbp/dictDetail/cache` | 按学期、`appealStatus` 查询申诉，并读取申诉类别 |
| GET `/sunlight/mobile/cameraRecord/listByNo/{id}`、`/utils/attach/listByServiceNo/{id}` | 读取识别记录和已关联附件。识别照片来自独立图片服务，已上传照片从体育站点的 `/file/study/{name}` 读取 |
| POST `/utils/attach/save`、DELETE `/utils/attach/deleteByAttachName` | 用 multipart 表单上传申诉照片，或按附件名删除已关联照片 |
| POST `/sunlight/mobile/appeal` | 复核原始记录后提交记录号、学期、类别、说明、运动数据及附件状态 |

## 小源电

> **令牌配置**　只查插座状态无需填写令牌。查询报价、查看储值卡或下单前，打开「个人 → 账号与登录 → 小源电」，粘贴自己的令牌并点击「保存」。应用会自动去掉 `Bearer` 前缀，在手机上加密保存令牌。
>
> **隐私提醒**　在电脑上登录小源电后，客户端可能将登录凭据缓存在本机硬盘上。令牌可用于下单和结束充电，请勿让 AI 扫描磁盘查找令牌，也不要上传登录缓存、令牌或含凭据的截图。

服务地址为 `https://api.dingdingzn.com`。除设备状态外，以下请求使用用户配置的小源电 Bearer 令牌，客户端检查业务码 `200` 后读取 `data`。

| 请求 | 用途 |
| --- | --- |
| GET `/uapp/charging/order/equipment` | 按 `equipmentCode` 查设备、站点和插座状态 |
| GET `/uapp/ext/station/{id}` | 获取电价和服务费，按充电时长计算报价 |
| GET `/uapp/charging/order/payment` | 按站点、金额和时长查询可用储值卡 |
| POST `/uapp/charging/order` | 用户确认后提交设备、插座、时长、金额和储值卡，读取 `orderId` |
| PUT `/uapp/charging/order/finish` | 按订单号结束充电 |

订单列表只保留本次进程发起的订单。重启应用或下单后未收到订单号时，请到小源电小程序核对。

## 重邮一卡通

**默认构建未配置网关密钥，登录页不收集账号和密码。** 可直接导入本地账单，查看最近六笔流水。下表说明已配置版本的调用关系，网关使用 HTTP，请勿用真实账号调试或分发含密钥的 APK。

| 网关请求 | 用途 |
| --- | --- |
| POST `/ZNCard-Access/appEntrance!newid.action` | 获得本次登录票据 |
| POST `/ZNCard-Access/appEntrance!gateWay.action` | 按业务类型处理登录、余额、校园卡流水、食堂流水、水控历史、待结订单、开阀和结算。开阀未返回有效单号时，客户端还会尝试结算本次新增的挂单 |

[CardClient](android/src/main/kotlin/CampusCard.kt) 中的 `balance`、`water/open` 等名称用于应用内部转发。旧版 H5 则调用另外配置的 HTTPS 服务，具体路径见[旧版一卡通接口](docs/uni-app.md#重邮一卡通)。

## AI 服务

三家服务均使用 `POST` 和用户自己的 Bearer 密钥。请求体包含 `model`、`messages`、`max_tokens`，从 `choices[0].message.content` 读取文本。下表列出源码中的默认配置。

| 服务 | HTTPS 接口 | 模型 |
| --- | --- | --- |
| 通义千问 | `https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions` | `qwen3-vl-plus` |
| DeepSeek | `https://api.deepseek.com/chat/completions` | `deepseek-flash` |
| ModelScope | `https://api-inference.modelscope.cn/v1/chat/completions` | `Qwen/Qwen3.5-397B-A17B` |

开启雨课堂 AI 答题会发送题目图片链接或图片内容。启用备用切换时，主用请求失败后，相同题目可能发给其他已配置的服务商。

## 构建与验证

Windows 环境需要 Python 3.9+、JDK 21、Android SDK Platform 35 和 Build Tools 35.0.0。设置 `JAVA_HOME` 和 `ANDROID_HOME` 后，在仓库根目录运行以下命令。首次运行需要联网下载依赖。

```powershell
# 编译并运行 JVM 和 Robolectric 离线测试
python android/build.py --check --test --android-test

# 打包并检查 APK 内容及权限
python android/build.py --test
```

安装包生成在 `android/build/AppTong-2.0.apk`。构建脚本自动采用本机的 `android/CardConfig.local.kt`。该文件已被 Git 忽略，只有保留有效本地配置的工作区才能直接打出 HTTP 完整版。新克隆的仓库默认打出标准版。

离线测试使用构造数据，无法验证真实平台的可用性、现场签到或交易结果。账号、密钥和签名文件请留在本机，排查问题时请勿上传含 Cookie、学号、二维码、定位或账单的截图与日志。

- [Android 构建、权限与本机缓存](android/README.md)
- [旧版 uni-app / H5 开发说明](docs/uni-app.md)保留旧工程的接口与打包方式。旧版 H5 通过[本地中间件](server/xiaoyuandian.mjs)提供 `/api/xiaoyuandian` 下的设备、报价和订单接口。该中间件和旧版 VPN 插件均不参与 Android 2.0 构建。
