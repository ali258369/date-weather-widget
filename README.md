# 日期和天气（中转）小部件

4×1 日期 + 天气横条桌面小部件，原生 Android AppWidget（Java），读取系统时间与 ColorOS 系统天气数据，点击跳转日历 / 天气。

## 应用信息

| 项 | 值 |
| --- | --- |
| 应用名称 | 日期和天气（中转） |
| 包名 | `com.eta.dateweather` |
| 版本 | versionName `1.2` / versionCode `3` |
| minSdk | 28（Android 9） |
| targetSdk | 35 |
| 权限 | `RECEIVE_BOOT_COMPLETED`；运行时依赖无障碍 / Root 增强能力 |

## 功能简述

- 横条小部件展示日期、星期与当前天气（图标 + 温度）。
- 点击部件分别跳转 ColorOS 日历 / 天气应用。
- 时间滴答由动态广播驱动；天气库变化通过 root `inotifyd` 监听 `weather.db` / `weather.db-wal` 写入事件，收到 `WEATHER_DB_CHANGED` 广播后立即刷新；进程被杀后由兜底周期与下次唤醒自愈重启。
- 天气数据源为 ColorOS 系统天气数据库，非第三方云端接口。

## 目录结构

```
proto/
  AndroidManifest.xml
  res/
    drawable/   天气 / 日出日落矢量图标
    layout/     小部件 RemoteViews 布局
    values/     字符串
    xml/        AppWidget Provider 元数据
  src/com/eta/dateweather/
    DateWeatherApp.java            轻量事件入口与 root 监听进程管理
    DateWeatherWidgetProvider.java 部件刷新 / 点击跳转 / 天气库读取
apk/            APK 的 base64 分片（见下节复原脚本）
build.sh                           原构建脚本（aapt2 + javac + d8 + apksigner）
reconstruct-apk.sh                 从分片复原 dateweather-1.2.apk
说明.txt                            备份说明与功能备注
```

## 构建

`build.sh` 中的工具链路径为作者原机路径，复现构建前需按本机环境修改：

- `AAPT2`（aapt2 可执行文件）
- `ANDROID_JAR`（android-35 平台 jar）
- `D8_JAR` / `APKSIGNER_JAR`（build-tools 内 d8、apksigner）
- 签名密钥路径（本仓库未收录调试密钥）

构建产物为 `DateWeatherWidget.apk`，流程：aapt2 compile → aapt2 link → javac → d8 → 打包 dex → apksigner 签名。

## 安装包（base64 分片入库）

受上传通道限制，二进制 APK 无法直接作为可安装文件提交，故安装包以 base64 文本分片存放在 `apk/` 目录（`apk/dateweather-1.2.apk.b64.00`、`apk/parts/`、`apk/parts2/`）。

复原方法：

```
bash reconstruct-apk.sh
```

脚本按固定顺序拉取全部分片拼接、`base64 -d` 解码生成 `dateweather-1.2.apk`，并打印 MD5 供核对。

- 文件名：`dateweather-1.2.apk`
- 大小：55,817 字节
- MD5：`af254f615e15001bac19e5e47207efa0`（已用远端分片解码核对一致）
- 原始附件：https://aka.doubaocdn.com/s/tfrFGUwhQA

## 备注

- 调试签名密钥（storepass / keypass `android`）未纳入本仓库。
- 天气实时刷新依赖 Root 监听系统天气库；非 Root 环境仅按系统兜底周期刷新。
- 适配机型为 ColorOS / HyperOS，其他 ROM 的系统天气库路径可能不同。
