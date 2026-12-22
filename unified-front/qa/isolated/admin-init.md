# 首次管理员与登录验收

旧版前端忽略 HTTP 200 中的业务 401。新前端先判业务码，HTTP 401 也停留在登录页，管理员入口只填写用户名。没有修改日常数据库或启动日常服务。

全新 V58 隔离库在初始化前没有 admin 和 ADMIN 行。首次初始化只适用于没有任何 ADMIN 且没有同名账号的库。已有账号应走原有密码管理流程，不可通过本开关重置或提权。

授权启动时只向目标后端进程提供两个临时环境变量。PROJECTAGENT_INIT_ADMIN 设为 true，PROJECTAGENT_INITIAL_PASSWORD 由管理员私下设置，至少16个字符且不超过72个 UTF-8 字节。不要把口令放入命令行、源码、日志或对话。成功后从启动环境移除两项设置。默认不启用。创建和审计同事务。无需打开旧的演示登录模式。

隔离复查使用 JDK 21，在 platform-server 执行 mvn.cmd -o -B -ntp -f pom-login-qa.xml "-Dtest=ReportControllerTest,OrgServiceTest" package，再在 unified-front 执行 node qa/isolated/role-run.mjs --login-check。专用构建输出 login-qa-boot.jar，避免重命名被占用的默认产物。脚本仅使用临时数据库，随机生成初始密码，两次启动换用不同初始化值，验证原密码仍可登录、错误密码显示业务提示及受保护接口可访问。
