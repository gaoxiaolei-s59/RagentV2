# RocketMQ 普通消息 Demo

`RocketMqDemoTest` 使用项目已有 rocketmq-client 依赖，不启动 Spring。

流程：消费者订阅 `RagentDemoTopic` 的 `DemoTag` → 生产者同步发送 UTF-8 文本 → Broker 存储并投递 → 消费者回调处理 → 返回 `CONSUME_SUCCESS`。
测试使用消息 Key 区分每次运行，等待最多 45 秒，并断言实际收到的消息内容。
`SEND_OK` 表示 Broker 确认发送成功，不代表消费者已处理，所以 Demo 分别检查这两个阶段。

## 本机运行

已有 Docker 容器 rmqnamesrv、rmqbroker，Broker 对宿主机发布地址为 127.0.0.1:10911。
NameServer 用于查询路由，消息由客户端直接发送给 Broker。

```bash
docker start rmqnamesrv rmqbroker
# 等服务启动后执行；本 Demo 使用独立 Topic，不操作业务 Topic。
docker exec rmqbroker sh mqadmin updateTopic \
  -n rmqnamesrv:9876 -b 127.0.0.1:10911 -t RagentDemoTopic -r 1 -w 1
```

在项目根目录，使用 JDK 17：

```bash
JAVA_HOME=/Library/Java/JavaVirtualMachines/jdk-17.jdk/Contents/Home \
mvn -pl framework -am test -Dtest=RocketMqDemoTest \
  -Dsurefire.failIfNoSpecifiedTests=false -Drocketmq.demo.enabled=true
```

IDEA 中也可以运行测试类，在运行配置的 VM options 添加：

```text
-Drocketmq.demo.enabled=true
-Drocketmq.namesrv.addr=127.0.0.1:9876
```

运行后会输出“生产者发送结果：…SEND_OK…”及“消费者收到：你好，RocketMQ！”，两条日志顺序可能不同。
不指定 `rocketmq.demo.enabled=true` 时跳过，普通 Maven 测试不依赖 MQ。
同一消费者分组中的实例会分摊消息，本 Demo 应单独运行，避免同时运行多个实例争抢消息。

## 与实际业务的关系

- Topic：消息类别，例如文档解析任务；生产者和消费者必须使用相同 Topic。
- Tag：同一 Topic 下的过滤条件；这里订阅 DemoTag。
- Key：业务追踪标识，这里每次生成 UUID，实际可使用文档 ID。
- Group：客户端分组；生产者分组和消费者分组无需同名。
- 消费成功返回 `CONSUME_SUCCESS`；业务处理失败时返回 `RECONSUME_LATER`，请求稍后重试。
- 消息可能重复投递，实际处理逻辑应按业务 ID 做幂等；Demo 只演示普通消息收发。

此 Demo 直接使用原生客户端。现有 MessageQueueProducer 只有接口，本次不扩展业务实现。
官方示例：https://rocketmq.apache.org/docs/4.x/quickstart/02quickstartWithDocker/
