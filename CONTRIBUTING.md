# 贡献指南 (Contributing Guide)

感谢关注并参与 **琉声 LuSound** 的开发与完善！提交代码或文档改动前，请先阅读本指南以及 [架构说明](docs/architecture.md) 和 [测试说明](docs/testing.md)。

## 开发环境准备

1. **JDK 21**
2. **Android SDK**：需安装与 CI 一致的编译平台与构建工具（`compileSdk 37`、`build-tools 36.0.0`），并配置 `ANDROID_HOME` 或 `local.properties`。
3. 克隆仓库并构建 Debug 包：

```bash
git clone https://github.com/ion-lgb/lusound.git
cd lusound
./gradlew :app:assembleDebug
```

国内网络环境可启用阿里云 Maven 镜像：

```bash
./gradlew -PuseAliyun=true :app:assembleDebug
```

## 开发与提交流程

1. Fork 本仓库并从 `main` 创建特性或修复分支（如 `feat/...`、`fix/...`、`docs/...`）。
2. 遵循 [Conventional Commits](https://www.conventionalcommits.org/) 规范编写提交信息（例如 `feat:`、`fix:`、`docs:`、`refactor:`、`test:`、`ci:`、`chore:`）。
3. 切勿将签名密钥库（`.jks` / `.keystore`）、本地 `local.properties`、私有云账号密码或令牌、受版权保护的音频样本提交到版本库。
4. 涉及数据库表结构变更时，需提供迁移脚本并同步更新 JVM 迁移测试及 Room schema 导出；涉及上游代码或新增第三方依赖时，请同步检查许可证兼容性与 [NOTICE](NOTICE)。

## 提交 PR 前的检查清单

请在提交 Pull Request 前确保以下命令在本地通过（与 CI 保持一致）：

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug --console=plain --stacktrace
```

如需运行设备侧仪器测试或 Navidrome / Jellyfin 联调测试，请参考 [docs/testing.md](docs/testing.md)。如改动引入或消除了 Lint 告警，请参考 [docs/lint-baseline.md](docs/lint-baseline.md)。

## 许可证与行为准则

- 本项目基于 [GNU General Public License v3.0](LICENSE) 发布，提交的贡献将默认按同一协议开源。
- 所有参与者请遵守本项目的 [行为准则 (CODE_OF_CONDUCT.md)](CODE_OF_CONDUCT.md)。
