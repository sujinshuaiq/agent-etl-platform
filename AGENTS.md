# agent-etl-platform 工作约定

## 开工

1. 在仓库根目录读取本文和 `AGENT_SPEC.md`，执行 `git status`。工作区不干净时停止并报告，用户明确指定的例外保持原样。
2. 先跑下方完整验收，记录基线。基线失败先报告，暂停改动。
3. 每轮只处理一两个相关问题。先用最小输入复现，再改实现并补回归测试。交付前对最终文件重跑完整验收。

## 边界

- 后端只改 `src/main/java` 和 `src/test/java`。项目级工作流放在本文和 `harness/`。遵守 `AGENT_SPEC.md` 的接口和分工。
- 保持 DAG 语义、调度接口、任务协议、公共符号及数据库结构稳定。禁止执行 DDL 或迁移。测试使用隔离输入，避免连接本地业务库。
- 不增加依赖，不改 `pom.xml`、`application.yml`、`DataForgeApplication.java`、`.github/`、`deploy/`、`infra/`、`.env`、密钥或 CI 配置。日志和报告不得包含密钥、连接串或用户敏感数据。

## 分支与交付

- 长期保留 `main` 和 `develop`。从最新的 `develop` 切出 `feature/<主题>`，只暂存本任务文件。
- 用户授权推送后，按功能提交并向 `develop` 发起 PR，附验证结果。发布时由 `develop` 向 `main` 发起 PR，遵守远端审查要求。
- 合并后核对远端提交与验收版本的文件树。将发布结果快进同步回 `develop`，仅清理已合并且未新增提交的本任务特性分支。不强推。

## 验收

在根目录使用 PowerShell 7、JDK 17 和 Maven（本机验证版本为 3.10.0），运行

```powershell
pwsh -NoProfile -File ./harness/verify.ps1
```

默认离线执行。首次缺少依赖且允许联网时，追加 `-Online`，使用 `harness/.m2/` 缓存并复用用户目录中的 Maven 依赖。脚本按顺序执行以下步骤，首次失败即退出。clean 会清理 Maven 的 `target/`。

| 步骤 | 命令 | 检查 |
| --- | --- | --- |
| lint | `mvn -o -B -Dmaven.compiler.fork=true -Dmaven.compiler.showWarnings=true clean test-compile`，为 javac 设置 `JDK_JAVAC_OPTIONS=-Xlint:all -Werror` | 主代码和测试均编译，编译警告视为错误 |
| test | `mvn -o -B -DfailIfNoTests=true test` | 核对 Surefire 总数、失败、错误和跳过数 |
| build | `mvn -o -B -DskipTests package` | 确认生成 `target/agent-etl-platform.jar` |

调度校验回归可单独运行 `mvn -o "-Dtest=CronParserTest" test`。用固定时间验证下一次触发严格晚于起点。对越界值和空列表项，检查 `isValid` 与 `validate` 的结果一致。

本轮引入的失败须修复或仅撤回自己的改动，再复验。交付前执行 `git diff --check`、`git diff --stat` 和 `git status --short`，单列未跟踪文件。报告改动原因、基线和最终结果、遗留问题。
