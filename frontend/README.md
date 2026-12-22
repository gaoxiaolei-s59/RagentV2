# RAgent 聊天和知识库前端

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

重新打开原会话可以继续追问。新会话独立开始，同一账号下其他会话的历史和摘要不会带入。

## 知识库和文档切块

后端需启用 `pgsql`，完成 [004、005、007 切块、向量与任务投递初始化](../docs/knowledge/chunking.md#首次部署) 并配置 RustFS、RocketMQ 和硅基流动密钥。登录后点击侧栏的「知识库」，或访问 [知识库管理](http://127.0.0.1:5173/#knowledge)。手机端可使用顶部的书架图标。

1. 新建知识库，设置默认长度和重叠。更新知识库配置只影响之后上传的文档。
2. 打开知识库，点击「上传文档」选择或拖入一个文件。上传完成后进入切块设置。已有文档可点击文件名打开，右侧菜单支持原件预览、下载、重命名、启停和删除。原件预览支持 TXT、MD、CSV 和 PDF。
3. 选择自动、递归、固定长度或表格切块。表格选项仅对 CSV、XLS、XLSX 开放。点击「开始切分」等待后台完成，查看来源、正文和预估 token 数。参数改变后需重新预览或恢复原参数才能确认。
4. 点击「确认入库」并核对替换提示。页面每秒查询一次任务，按阶段展示排队、切分、向量化和入库进度，成功后自动切换到「已入库」。发布失败时可重试原任务，预览已失效时需重新生成。

页面通过 URL 片段定位知识库和文档。当前标签页的 `sessionStorage` 按账号和文档记录最新预览或任务 ID，不保存切块正文。刷新或重新进入同一文档会重新查询后端。关闭标签页不会取消已提交的任务，其他标签页可从文档状态查看结果。停止跟踪只停止当前页面的查询。

完整调用顺序、任务状态和数据表见[文档切块流程](../docs/knowledge/chunking.md#从页面到正式切块)。

## 测试与构建

在 `frontend` 目录运行 `npm test` 和 `npm run build`。本地开发由 Vite 代理。发布 `dist/` 时需要将同域的 `/auth/`、`/api/user`、`/rag/v3/` 和 `/knowledge-base`（含根路径及子路径）代理到同一后端，转发 `s-token` 请求头和 SSE 流，关闭 SSE 响应缓冲。文件上传需允许至少 51 MB 的请求体。
