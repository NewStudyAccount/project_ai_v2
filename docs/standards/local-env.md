# 本地虚拟机组件环境

宿主机直连本机虚拟机 `192.168.99.100`（不使用 `localhost` / `127.0.0.1`），本地开发配置直接填入各服务 `application.yaml`（核查日期：2026-12-26）。

## 组件清单

| 组件 | 访问地址 / 端口 | 状态 | 版本 | 账号 / 密码 |
| --- | --- | --- | --- | --- |
| MySQL | `192.168.99.100:3306` | 运行中 | `8.0.42` | `root` / `123456` |
| Redis | `192.168.99.100:6379` | 运行中 | `8.10.2` | 默认用户 / `123456` |
| Nacos | HTTP `http://192.168.99.100:8848/nacos`<br>gRPC `192.168.99.100:9848` | 运行中 | `2.5.1`（单机） | `nacos` / `nacos` |
| MinIO | API `http://192.168.99.100:9000`<br>Console `http://192.168.99.100:9001` | 运行中 | `RELEASE.2025-04-08T15-41-24Z` | `minio_admin` / 见 1Panel 面板 |
| Elasticsearch | `192.168.99.100:9200` | 已暂停 | `9.5.5` | — |

## 连接要点

- **MySQL**：服务端默认 `utf8mb3` 与 `SYSTEM` 时区。各系统新建独立空库（勿复用库内旧表）并显式指定 `CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci`；JDBC URL 携带 `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true&characterEncoding=UTF-8`。
- **Nacos**：已开启鉴权，已有命名空间 `public`、`local`、`test`；业务系统按自身 Group 与 Data ID 隔离配置。
- **MinIO**：业务桶设为私有访问，按需在控制台配置专用凭据。
