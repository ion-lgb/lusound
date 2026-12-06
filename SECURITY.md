# Security Policy / 安全策略

## 支持的版本

LuSound 目前处于持续开发阶段，安全修复仅应用于 `main` 分支与最新正式发行版本：

| 版本 / 分支 | 支持状态 |
| :--- | :--- |
| `main` / 最新 Release | :white_check_mark: 支持安全更新 |
| 更早版本 | :x: 不再维护 |

---

## 漏洞反馈

**请勿通过公开的 GitHub Issue 提交安全漏洞。**

如果你在 LuSound 中发现了安全隐患（例如：私有云服务器凭据/令牌泄漏或错误发送、`CredentialVault` / `SavedServerInterceptor` 鉴权链路绕过、封面下载白名单绕过、NCM/音频解析内存安全或路径穿越问题、依赖组件漏洞等），请通过以下私密渠道联系维护者：

1. **Email**：发送报告至 **maxssr6@163.com**，邮件标题请注明 `[Security] LuSound: <简短描述>`。
2. **GitHub**：联系 [@ion-lgb](https://github.com/ion-lgb)（或通过仓库安全公告通道反馈）。

请在报告中尽量包含：
- 漏洞详情与潜在影响范围
- 复现步骤或最小复现示例（请勿附带真实账号密码或个人令牌）
- 受影响的 LuSound 版本、Android 版本与设备信息

### 响应时间

- **确认收到**：3 个工作日内
- **评估与定位**：7 天内
- **修复与披露**：验证修复后发布新版本并在 Release Notes 中同步说明。

---

## 使用安全提示

- 连接 Navidrome / Subsonic、Jellyfin 或 Plex 服务器时，公网环境请务必使用 **HTTPS**；明文 HTTP 仅建议用于受信任的局域网。
- 提交日志或截图至公开 Issue 前，请先脱敏服务器地址、用户名、密码及 `X-Plex-Token` 等敏感凭据。
