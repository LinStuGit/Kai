# Kami 手机桥接守护进程

`com.kami.app.phonebridge.PhoneBridgeService` 是 ShiritaiBot Phone Bridge 插件的手机端。它是 `START_STICKY` 前台服务，维持一条 MQTT 长连接，只在事件发生时上行；插件不轮询手机。

## 启动

通过 Shizuku 的 shell 身份（或任意有 `am` 权限的 shell）启动：

```sh
am start-foreground-service -n com.kami.app/.phonebridge.PhoneBridgeService \
  --es host 192.168.1.10 --ei port 1883 \
  --es prefix shiritaibot/phone --es device phone \
  --es client_id kami-phone --ei keepalive 120
```

参数会保存到 SharedPreferences，开机后由 `PhoneBridgeBootReceiver` 自动重启。没有配置 host 时服务不会启动链路。

## 主题

- 事件：`shiritaibot/phone/phone/events`
- 状态：`shiritaibot/phone/phone/status`（LWT `offline`，上线发 `online`）
- 命令：`shiritaibot/phone/phone/commands`
- 结果：`shiritaibot/phone/phone/results`

完整协议见 ShiritaiBot 仓库 `examples/plugins/phone_bridge/PHONE_PROTOCOL.md`。

## 当前实现

- 事件：电量低、网络变化、链路状态。
- RPC：`ping`、`exec`、`query`、`read_screen`、`screenshot`、`touch`、`key`、`input_text`、`app`、`notify`/`nudge`。
- 有 Shizuku 时 shell 命令走 `ShizukuRunner`；否则退化为应用 uid 的 `sh -c`。
- `reminder_add` / `calendar_add` 在此最小实现里返回 unsupported。

## 注意

服务 `android:exported="true"`，目的是允许提权 shell 启动以做联调；正式发布应收紧为签名权限或改由应用内入口启动。危险 shell 操作依赖 Shizuku 授权，默认不 fail-open。
