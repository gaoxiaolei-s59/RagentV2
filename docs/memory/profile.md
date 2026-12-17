# 长期记忆与用户画像

[记忆总览](memory.md) · [会话摘要](summary.md) · [建表与回滚](storage.md)

画像是登录用户跨会话复用的结构化信息。每个用户的每个字段仅保留一个当前值。服务端通过 `UserContext.getUserId()` 确定归属，使用 MyBatis-Plus 读写 PostgreSQL，无需 Embedding 或向量检索。

## 从聊天保存

在一次提问里单独写一条明确指令。推荐用“请记住我的字段是内容”或“记住：字段=内容”。

| 输入 | 效果 |
| --- | --- |
| 我的职业是后端工程师 | 不写入画像 |
| 请记住我的职业是后端工程师 | 保存 `occupation` |
| 记住：技术栈=Java、Spring Boot、PostgreSQL | 保存 `tech_stack` |
| 帮我记住我叫小周 | 保存 `name` |
| 记住，回答尽量简短 | 保存通用偏好 `preference` |
| 别记住我的职业 | 不写入画像，已有值保持不变 |

[指令解析](../../rag/src/main/java/org/puregxl/ragent/rag/rag/core/memory/profile/ProfileCommand.java)只处理以“记住”“请记住”“帮我记住”开头的单行输入。优先按指定字段解析，也识别“我叫”“我是”。带分隔符的自由表达或“我喜欢”“我习惯”“以后”等偏好表达会写入同一个通用偏好字段。每次更新使用一个字段，通用偏好会被下次通用偏好覆盖。

只有问答首次成功写入 `COMPLETED` 且正文非空时才处理指令。停止、失败、超时、模型回复和摘要均不产生画像。系统在发送 `done` 前尝试写入，写入失败不改变已保存的问答。以查询接口的结果为准。画像保存失败或未能识别时，可以使用下方接口直接设置。

## 管理当前账号的画像

在聊天侧栏打开「长期记忆」，可查看当前账号已保存的字段。点击铅笔修改内容，点击垃圾桶并确认后删除。手机上先展开侧栏。面板每次打开都会重新读取服务器数据。

以下命令使用[登录](../../system/README.md)返回的 `data.token`。接口统一返回项目的 `Result`，GET 的 `data` 为字段名到值的映射。修改与删除只影响当前账号。

```bash
base=http://127.0.0.1:18080/rag/v3/memory/profile
curl -sS -H "s-token: ${TOKEN:?请先登录}" "$base"
curl -sS -X PUT -H "s-token: $TOKEN" -H 'Content-Type: application/json' \
  "$base/occupation" -d '{"value":"后端工程师"}'
curl -sS -X DELETE -H "s-token: $TOKEN" "$base/occupation"
```

| 中文字段 | API 键 | 中文字段 | API 键 |
| --- | --- | --- | --- |
| 称呼 | `name` | 职业 | `occupation` |
| 语言 | `language` | 技术栈 | `tech_stack` |
| 编码风格 | `coding_style` | 回答风格 | `answer_style` |
| 项目 | `project` | 偏好 | `preference` |
| 框架 | `framework` | ORM | `preferred_orm` |

每个字段限制 1 到 160 个字符，禁止换行。规则会拦截部分明显的密钥、密码等内容，无法识别所有敏感信息。请勿把凭证发进聊天，原始问题仍按会话历史保存。

## 读取和删除

- 按最近修改时间优先选择完整字段。默认 `rag.memory.profile.max-tokens=400`，按序列化后的 JSON 估算。设为 0 可关闭画像注入，手动管理与明确保存指令仍可用。
- 更新比较用户发起操作的时间。删除时清空值，仅保留键和时间，防止早先发起的聊天任务晚完成时恢复旧值。
- 删除会话不清空跨会话画像。删除画像字段也不会修改过去的原始对话和会话摘要。如需同时移除某次聊天留下的记录，需另行删除对应会话。
