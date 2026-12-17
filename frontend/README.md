# RAgent 聊天前端

React + Vite 聊天页面，使用 [system 登录接口](../system/README.md) 和 PostgreSQL 会话存储。登录后仅在当前标签页的 `sessionStorage` 保存凭证，刷新时通过 `GET /api/user` 恢复身份。聊天、停止生成和会话管理请求统一携带 `s-token` 请求头。

点击侧栏底部的退出按钮会调用 `POST /auth/logout`。退出或登录过期时会清除当前页面的用户信息和对话，重新登录后可从历史列表继续提问。

## 本地启动

启动 PostgreSQL，按照[数据库说明](../rag/src/main/resources/db/pgsql/README.md)依次初始化知识库、用户表和[会话与记忆表](../docs/memory/storage.md)。需要一个已有的 `t_user` 账号，建表脚本不创建默认用户。数据库连接账号与网页登录账号用途不同。

在项目根目录使用 JDK 17 启动后端。默认启用 `pgsql`，监听 18080。

```sh
mvn -pl bootstrap -am -DskipTests package
java -jar bootstrap/target/bootstrap-1.0-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=18080
```

如需使用硅基流动，在启动 Java 进程前给后端设置 `SILICONFLOW_API_KEY`，也可以准备好[本地 Ollama 兜底模型](../bootstrap/README.md)。不要在前端配置模型密钥。

在另一个终端从项目根目录启动前端，推荐 Node.js 22.12 或更新版本。

```sh
cd frontend
npm ci
npm run dev
```

打开 [http://127.0.0.1:5173](http://127.0.0.1:5173)。如果后端使用其他端口，例如 8080，改用以下命令。

```sh
RAG_BACKEND_URL=http://127.0.0.1:8080 npm run dev
```

## 聊天与会话

- Enter 发送，Shift + Enter 换行。快捷提示只填入草稿。点击「新建对话」后，第一条消息触发后端建会话。
- 通过 [SSE 接口](../docs/memory/api.md) 接收思考过程和正文。停止时提交当前任务 ID，继续等待终态。断线不会自动重复提交问题。
- 搜索按会话标题匹配。历史按轮次分页，支持重命名和删除。生成期间请先停止或等回答完成再切换会话。

新会话只继承同一账号的用户画像。在聊天中单独发送“请记住我的职业是后端工程师”，回答下方会显示保存结果。在侧栏打开「长期记忆」即可查看、修改或删除已保存的字段。详见[画像接口](../docs/memory/profile.md)。

## 测试与构建

在 `frontend` 目录运行 `npm test` 和 `npm run build`。发布 `dist/` 时需要将同域的 `/auth/`、`/api/user` 和 `/rag/v3/` 代理到同一后端，转发 `s-token` 请求头和 SSE 流，关闭代理响应缓冲。
