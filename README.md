# 邻之惠 · NearPerks

邻之惠是一个基于 Spring Boot 的本地生活秒杀平台。用户可以搜索附近商铺、抢购限时优惠券，在「我的订单」中查看下单进度、模拟支付或取消订单。

![邻之惠首页](docs/home-1280.png)

## 快速开始

准备 JDK 8、Maven、Docker Compose V2 和 PowerShell 7。启动 Docker，确保 `JAVA_HOME` 指向 JDK 8，在项目根目录运行以下命令。重启已有数据库时使用首次设置的密码。

```powershell
$env:LAB_PASSWORD = Read-Host '输入本地数据库密码' -MaskInput
./scripts/start.ps1 -Build
```

项目启动后，在浏览器中访问 `http://127.0.0.1:18081/`。

搜索「云间咖啡」，选择当前场次抢券。首次抢券会自动创建体验账号，点击右上角的用户名可以切换账号。

## 项目结构

- [后端服务](src/main/java/com/nearperks)　Spring Boot、MyBatis-Plus 和 MySQL 处理商铺、优惠券和订单业务。
- [前端页面](src/main/resources/static)　随应用一起发布，无需单独构建。
- [数据库脚本](src/main/resources/db)　首次启动时由 MySQL 容器初始化表结构与示例数据。
- [单元测试](src/test/java/com/nearperks)　运行 `mvn test` 执行。

## 核心功能

**商铺查询**　支持按关键词搜索和按品类筛选。商铺详情优先从 Caffeine 和 Redis 读取，缓存未命中时通过 Redisson 协调重建。商铺更新后，通过 Kafka 通知其他实例清理本地缓存。

**优惠券秒杀**　Redis Lua 校验购买资格、预扣库存并登记投递任务。Kafka 消费者异步创建订单，每个账号每场限领一张券。重复提交会返回原订单号。

**订单管理**　建单后 15 分钟内可以模拟支付或取消。订单取消或超时关闭后，库存自动返还给当前场次。

## 来源与许可

基于[黑马点评](https://gitee.com/xiang-yudong/hmdp) 的 `4b38c39` 版本改造，沿用 [MIT 许可证](LICENSE)。店铺和首页示意图片见[图片来源](docs/图片来源.md)。
