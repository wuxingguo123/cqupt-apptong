# uni-app / H5

以下为保留的旧版 uni-app / H5 开发记录。旧版页面、打包方式和原生插件仅供维护旧工程时参考。

## 本地开发

```powershell
pnpm.cmd install --frozen-lockfile --ignore-scripts
pnpm.cmd run dev:h5
```

底部设有「功能」「作业」「个人」三个入口，在 `src/pages.json` 注册。「作业」分为「全部作业」「长江雨课堂」「学在重邮」「学习通」，均只读取当前学期。「全部作业」按截止时间升序排列，无截止时间的作业放在末尾。长江雨课堂按重邮校历确认学期，Android App 内打开雨课堂官方页面作答和提交。学在重邮按平台标记的当前学期查询课程作业，并沿用原有提交方式。
在「个人」页填写重邮统一认证账号密码和小源电令牌。Android App 支持本机加密保存这些凭据，其他环境中的填写内容保留在本次会话内。手机 App 还可在此微信扫码登录雨课堂。功能页会直接使用对应的账号或凭据。
运行 `pnpm.cmd run build:custom app` 生成 App 资源，使用 HBuilderX 运行或打包 Android 应用。
打包 Android 时，从 HBuilderX 打开项目根目录，以合并语音播报所需的 `src/AndroidManifest.xml` 配置。
在仅支持 64 位的 x86_64 安卓模拟器上，使用包含 `x86_64` 原生库的自定义调试基座。若标准基座的日志出现 `WeexCore: spinWaitPeer timeout`，可用支持 32 位 `x86` 的模拟器或 ARM 真机调试。

## 毕业学分

在 Android App 的「个人」页设置校园账号后，打开「功能 → 毕业学分」。应用通过学校统一认证读取本人的主修成绩总表、学籍和培养方案对照。遇到校外访问提示时，连接校园网或能访问教务在线的校园 VPN 后重新同步。H5 提供教务在线成绩入口。

- 按学院、专业和年级匹配教务在线 2024 版培养方案及相应修订。正文总学分与各模块合计有出入时分别展示。未能确认版本时仅展示个人对照表，不推断毕业总要求。
- 按个人对照表的「获得学分」和创新实践认定项目统计。成绩总表仅取教务默认选中的通过记录，同一课程号重修只计一次。共用额度的专业方向课合并计算，必修和选修各自封顶。其他通过课程按素质教育、美育课程池及跨专业标记估算，归属不明的课程列为待确认。
- 「本学期选课」从教务课表读取选课状态和学分。未出分的课程先计入已修，重新同步时按成绩总表和本学期期末总成绩扣除未通过的课程。同一课程的理论、实验和多次排课只计一次。毕业进度仍受课程归属和模块额度限制。
- 缺口列表优先显示有选修缺口的模块，展开后选修课排在必修课前。必修课只列本学年应修完的课程。跨学期课程按最后一个开课学期判断，暑期课程按对应学年判断。只有其他学年必修缺口的模块不显示。选修要求和毕业总要求仍按完整方案核算。
- 进度条用绿色表示已通过和认定学分，蓝灰色表示在修，红色表示仍未通过且能匹配到模块缺口的学分。红段不计入进度，同一课程号只标一次，重修在读或通过后不再标红。
- 「学期变化」按当前方案回算首次通过、选课和项目认定学期。完整同步后仅在本机按账号和方案保存上次计入合计与时间。成绩、学籍原文和课程明细不写入本地存储。
- 合计与缺口供选课参考。替代课程、重复认定、分级免修、劳动教育、安全教育和体质健康等要求以学院及学校毕业审核为准。

运行 `pnpm.cmd run test:credits` 检查方案匹配、学分归类、重修去重与同步异常处理。

## 重邮一卡通

点击「功能」里的「重邮一卡通」可在原位展开或收起面板。面板不打开网页、其他应用或支付客户端。收起时清除本地账单和登录状态，已登录时会尝试通知服务端退出。收起面板不会结算用水订单。

仓库没有预设一卡通服务地址。默认版本可以粘贴本人账单查看流水，每行按时间、项目、金额、交易后余额排列，用逗号或制表符分隔。时间格式为 `YYYY-MM-DD` 或 `YYYY-MM-DD HH:mm:ss`，支出填负数，最后一列可省略。只展示最新一行提供的账单余额，不推算实时余额。

在线功能需要可信且经授权的一卡通服务。Android 和 H5 构建时可通过环境变量 `VITE_CAMPUS_CARD_ORIGIN` 指定 HTTPS 源站（不带路径或登录参数）。该服务会接收用户单独输入的统一认证码和一卡通密码，客户端不会读取「个人」页的校园密码，登录会话仅保存在内存中。H5 跨域部署需要服务端允许该网页来源。未配置时不会显示登录表单或发出请求。

客户端采用 [CQUPT_Card 的服务端接口格式](https://github.com/akdf13/CQUPT_Card/blob/ed948dd34a2fa6e3811e26ae9c7cc7173a501b0b/app/server/src/index.js)，这是第三方接口约定。学校统一认证首页和原版 App 网关均不能直接填作服务地址。当前项目不包含对应的在线服务或厂商密钥。

- 登录、退出使用 `POST /api/auth/login` 和 `POST /api/auth/logout`。余额、校园卡流水、食堂超市流水分别使用 `GET /api/balance`、`GET /api/transactions`、`GET /api/canteen`。
- 洗澡水控使用 `GET /api/water/orders` 和 `GET /api/water/history` 核对订单和历史记录。用户二次确认后才会发送 `POST /api/water/open` 或 `POST /api/water/settle`。操作结果不明时先刷新核对，客户端不会自动重发。暂未接入余额充值。
- 使用支持直接加载 TypeScript 的 Node.js 运行 `node --test tests/campus-card.mjs`。测试用本地构造的响应，不连接学校或操作设备。

## 小源电

从手机 App 首页进入「小源电」，App 会直接连接小源电服务。本地开发也可运行 `pnpm.cmd run dev:h5`，从首页进入 H5 页面。

插座状态可以直接查看。获取报价、查看储值卡和下单时，小源电自动使用「个人」页配置的 Bearer 令牌。网页端的令牌在本次浏览器会话中有效。同一个 App 或 H5 服务进程可查看该进程提交的订单并结束充电。应用或 H5 服务重启后，可到小源电小程序管理已有订单。

## AI 大模型

在「个人 → AI 大模型」添加通义千问（阿里云百炼中国内地）、DeepSeek 或 ModelScope 的 API 密钥，测试连接并选择主用密钥。开启备用切换后，主用失败时会尝试其他已添加的密钥。App 在本机保存模型配置，网页端配置在本次会话内有效。旧版雨课堂密钥会导入这里。

各功能可调用 `src/features/ai/client.ts` 的 `chatWithAi`，共用主用和备用密钥配置。雨课堂助手使用同一配置识别课堂题目。

## 雨课堂助手

从手机 App 的「个人」页添加雨课堂账号，选择学校使用的雨课堂服务器，再用微信扫码。用同一部手机时，可把二维码保存到相册，再从微信扫一扫中选择图片。

登录后会开始监听课程。在「雨课堂助手」查看最近六条活动并设置签到、答题和点名提醒。课堂监听需要 App 保持运行，锁屏或后台挂起可能中断监听。Android 系统通知需要授权，语音播报使用手机的语音引擎。

雨课堂功能由 App 直接联网，登录凭据和活动保存在本机。使用 AI 答题时，题目图片会交给所选服务商处理。

## 校园 VPN

从「功能 → 校园 VPN」直接进入[重邮 VPN 网页门户](https://vpn.cqupt.edu.cn/portal/#!/service)。App 在内置网页中打开，H5 在当前浏览器标签页打开。图书馆、学在重邮和智慧体育的 VPN 入口也指向该门户。App 仅允许门户跳转到 HTTP 或 HTTPS 网页，不会唤起 EasyConnect。

登录后在门户资源列表中选择学校为账号开放的网页。网页登录只在门户内生效，不会建立系统 VPN 隧道。智慧体育等直接请求校内接口的功能仍需设备能访问校园网。

校外访问智慧体育时，可在「智慧体育 → 连接内置 VPN」输入校园 VPN 账号，按提示授权 Android VPN 并完成验证。显示「校园 VPN 已连接」后点「返回应用」查看申诉。可在「管理内置 VPN」或系统通知中断开。此连接仅为本 App 路由学校网关授权的资源，不会自动启动或打开 EasyConnect。门户显示「No resources available」时，无需在网页中反复登录。

连接后，App 会检查学校下发的 IPv4 路由是否覆盖智慧体育服务器 `172.20.2.228`。如果提示未覆盖，请使用校园网或联系学校信息化办确认校外访问范围。路由覆盖只说明流量会经过隧道，查询结果还取决于服务器响应和账号权限。

内置连接需要包含 `native/android/spare-vpn` 的 ARM64 Android 安装包。标准调试基座和纯 x86 设备仍可使用网页门户。用 dex2jar 将提供的 Spare `v1.0.1-preview.123` APK 转成 JAR，再执行 `python native/android/spare-vpn/import-engine.py <APK> <JAR> <输出.aar>`。将生成的 AAR 和 `native/android/spare-vpn/src/main/java` 加入 DCloud 离线打包的 App 模块，合入同目录的 `AndroidManifest.xml` 声明，使用 Android API 34 或更新版本编译。混淆时保留 `cn.cqupt.apptong.sparevpn.CampusVpnActivity` 的公开静态方法，以及 `hacker.silverwolf.punklorde.vpnengine.**` 和 `go.**` 的类和成员。引擎的本地非商业构建保留 Spare 的许可与署名，分发前需按该许可处理。

在无法启动完整 uni-app 的 ARM64 兼容模拟器上，`native/android/spare-vpn/src/preview` 提供独立的原生验证入口。测试包共用内置 VPN 模块和学习模块的网络配置，可在同一个测试包内打开学校 VPN 门户和智慧体育网页版。其 VPN 仅作用于测试包，不会给另一个安装包或设备提供网络。

## 学在重邮

从首页进入「学在重邮」，Android App 自动使用「个人」页保存的统一认证账号登录。App 用 HTTP 客户端请求 `lms.tc.cqupt.edu.cn/login`，向 `https://ids.cqupt.edu.cn/authserver/login` 提交认证，再用 `/api/profile` 确认登录。登录后可查看学校待办和当前签到。「本学期课程」汇总该学期各门课的缺勤，按时间显示最近 6 条。登录 Cookie 保存在 App 进程内存中，重启后进入功能时会重新登录。

在底部「作业」或学在重邮的「待办事项」点「交作业」，可查看作业要求，填写文字或通过 Android 文件选择器添加附件。确认提交后，App 先上传附件，再向学校提交作业。出现提交结果待确认时，可在同一页核对学校的提交记录。

HBuilder Android 标准调试基座可通过内置的 OkHttp 直接连接学校接口。Android 离线打包也可将 `native/android/learning/src/main` 下的 Java 源码和资源加入宿主 App，再合并清单中的网络配置。如果宿主已有 `networkSecurityConfig`，将 LMS 和身份跳转两个域名的配置合入现有 XML。LMS 和身份跳转服务使用学校提供的 HTTP 地址，账号密码提交使用 HTTPS。启用 R8 时，在宿主混淆规则中保留 `-keep class cn.cqupt.apptong.learning.CampusLearning { public static *; }`，供 uni-app 原生桥接调用。

## 学习通

在 Android App 的「功能 → 学习通」查看作业汇总和缺勤记录。作业汇总只列出本学期未完成的作业，按截止时间从早到晚排列，无截止时间的放在末尾。在「个人 → 学习通」可以在本机加密保存账号和密码，也可以查看登录状态或打开官方登录页。App 使用官方页面的本机登录会话读取本人数据。

课程、作业和签到接口参考 Spare `v1.0.1-preview.123`。作业从 `/work/stu-work` 读取，使用发布或开放时间，以及能确认归属的课程日期，按重邮校历筛选。缺勤使用 `/v2/apis/active/student/activelist` 和 `/v2/apis/sign/getAttendInfo`，只显示本学期已结束且平台确认本人未签的记录。

## 图书馆预约

在 Android App 打开「功能 → 图书馆预约」，使用「个人」页设置的校园账号登录。可选择场馆、区域和预约时段，搜索或收藏座位，查看当前与历史预约，取消预约或登记暂离。学校开放考研周期预约权限后，可在「周期预约」创建预约、查看每日记录，以及按学校规则续约或取消。浏览器和 H5 可通过学校预约系统办理。 [重邮图书馆座位预约](https://zw.cqupt.edu.cn/)

文峰馆选座页可按楼层查看整层图。区域图支持双指缩放、放大后拖动，点击座位可显示编号。座位列表默认显示五排，点「显示更多位置」每次再展开五排。区域图根据所选日期和时段显示座位状态，黑色表示已占用。选座页显示区域图时每 30 秒刷新一次，也可手动刷新。

学校按闸机通行记录自动签到和签退。过闸后在「预约记录」刷新查看签到、签退时间。 [学校预约指南](https://zw.cqupt.edu.cn/#/guide)

## 智慧体育（功能六）

在 Android App 从首页或「学在重邮」打开「智慧体育」，即可用「个人」页保存的校园账号查询本人申诉。连接校园网或校园 VPN 后，App 用统一认证会话为体育门户申请 CAS 票据，再换取体育会话。学校登录页使用 HTTPS。可在「个人」页更新账号密码。

「我的申诉」可按学期切换可申诉、申诉中、申诉成功和申诉失败。「可申诉」汇总学校标记为可申诉且达到 1.5 公里的跑步记录，显示日期、距离和场地。点「发起申诉」会预填原记录的运动类型、开始和结束时间、里程。照片附件区会显示学校已上传的照片，可点击预览。可以把这次跑步的识别记录合成一张 JPG，也可以从相册选一张，再点「上传照片」。更换照片时，先确认移除旧照片。确认提交申诉时，App 会上传尚未上传的已选照片并核对附件关联。

从 Spare `v1.0.1-preview.123` 的 `classes3.dex` 中核对了 `SportsPortalClientKt` 的接口调用。学校门户的网页脚本也使用相同的 CAS 回调与登录接口。下面的路径均相对于 `http://172.20.2.228`。

| 方法和路径 | 用途 |
| --- | --- |
| `GET /portal/pages/casLogin/index` | 体育门户的 CAS 回调，接收统一认证返回的 `ticket` |
| `POST /api/oauth/fs/sys/login` | 发送 JSON `{ "ticket": "…" }`，登录成功时从 `data.access_token` 读取会话令牌 |
| `GET /api/oauth/getUserInfo` | 查询当前登录者的体育账号信息 |
| `GET /api/sunlight/mobile/statistics` | 查询考核要求和已完成次数 |
| `GET /api/sunlight/mobile/cameraRecord/list?dateStr=YYYY-MM-DD` | 查询当前登录者指定日期的识别记录 |
| `GET /api/sunlight/mobile/sportsResult/list?sportsType=1&yearTerm=…` | 查询所选学期的跑步记录，`distance` 的单位为米 |
| `GET /api/sunlight/mobile/sportsResult/{sportsResultNo}?yearTerm=…` | 读取申诉表单使用的原始跑步记录 |
| `GET /api/fbp/dictDetail/cache` | 读取学校维护的申诉分类 |
| `GET /api/utils/attach/listByServiceNo/{sportsResultNo}` | 核对这条跑步记录已有的申诉附件 |
| `GET /api/sunlight/mobile/cameraRecord/listByNo/{sportsResultNo}` | 查询这一次跑步关联的识别记录 |
| `POST /api/utils/attach/save` | 上传一张申诉照片，使用原运动记录号关联附件 |
| `GET /file/study/{attachName}` | 下载关联到当前跑步记录的已上传照片 |
| `DELETE /api/utils/attach/deleteByAttachName` | 经用户确认后移除这条跑步记录中的指定照片 |
| `POST /api/sunlight/mobile/appeal` | 提交经用户确认的申诉，传入学校学期请求头 |

学校阳光体育网页的「我的申诉」通过 `GET /api/fbp/yearTerm/listAll` 加载学期，通过 `GET /api/sunlight/mobile/appeal/listAll` 加载当前用户的申诉记录。状态参数 `appealStatus` 从 `1` 到 `4`，分别对应申诉中、申诉成功、申诉失败和已撤回。传入 `yearTerm` 时，查询参数和 `YEAR-TERM` 请求头使用相同学期。Android 离线包需要把校内接口地址 `172.20.2.228` 和识别图片地址 `172.24.0.22` 合入宿主的网络安全配置。

Spare 在查询时发送 `Authorization: Bearer <access_token>`，请求头另含 `X-FS-ORG: cqupt` 与 `X-FS-TYPE: portal-mobile`。APK 按业务码 `10200` 解析成功响应。实测 CAS 登录页和回调页面均返回 HTTP `200`。三个查询接口在未登录时也返回 HTTP `200`，但业务码为 `40401`。登录后的真实数据尚待校园账号实测。

项目从 DCloud 的 Vue 3 + TypeScript 模板初始化。 [模板源码](https://github.com/dcloudio/uni-preset-vue/tree/3e36c8165af5ab615ab331bc550a9c6fabcaf11e)
