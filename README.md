# 织星 / Weave Stars 🪁

**安卓上的本地角色陪聊应用。** 角色住在你的手机里：会聊天、会发动态、会写日记、会在你忙的时候主动找你。

纯 Java 本地实现，数据全部存在手机本地，不上传、没有统计和广告 SDK。模型接口自己填地址和 Key，想接哪家接哪家。

## 界面

<p>
  <img src="docs/screenshots/messages.jpg" width="200" alt="消息">
  <img src="docs/screenshots/moments.jpg" width="200" alt="空间动态">
  <img src="docs/screenshots/diary.jpg" width="200" alt="日记">
  <img src="docs/screenshots/settings.jpg" width="200" alt="设置">
</p>

## 为什么用织星

- **角色是活的**：人格卡（名字、性格、称呼、补充设定、音色）直接进系统提示词；角色有自己的日记、空间动态、今日心情和记忆星图，不只是问答机器
- **主动消息**：角色会按自己的节奏找你聊天，通知点开直达对应页面
- **单聊 + 群聊**：多个角色拉一个群，看她们互相搭话
- **QQ 机器人**：扫码绑定，把角色带到 QQ 里私聊回推
- **老手机友好**：minSdk 24，刻意保留旧设备兼容，低配机也能跑
- **好看**：主题壁纸与取色、液态玻璃 dock、气泡装扮、表情包管理
- **数据在自己手里**：本地备份与恢复，换机自己导

## 下载

到 [Releases](https://github.com/xbai77676-arch/weave-stars/releases) 下载最新 APK，覆盖安装即可升级（不要卸载，数据会丢）。

首次打开后，在「模型接口」里填上你自己的模型服务地址和 Key 就能开始聊。Key 只存在本机。

## 主要功能

- 角色人格卡：名字、介绍、性别、性格、称呼、补充设定、音色提示词、圆形头像
- 单聊与群聊、日记、空间动态、今日心情、记忆星图、插件开关、表情包管理
- QQ 机器人扫码绑定、角色绑定、私聊回推（不支持发布 Qzone 说说）
- 主题壁纸与取色、液态玻璃 dock、气泡装扮、本地备份与恢复
- 语音输入与音色克隆样本（需麦克风权限，可拒绝）

## 编译

需要 JDK 17 和 Android SDK（compileSdk 35 / minSdk 24 / targetSdk 28）。

放好签名文件 `keystore/weavestars.keystore`，在 `local.properties` 里填 SDK 路径和签名密码：

```properties
sdk.dir=/path/to/android-sdk
weavestars.storePassword=your-password
weavestars.keyPassword=your-password
```

密码也可以走环境变量 `WEAVESTARS_STORE_PASSWORD`、`WEAVESTARS_KEY_PASSWORD`。然后：

```bash
python build.py
```

产物是根目录下的 `weavestars.apk`。Gradle 位置默认取上级目录的 `gradle-8.7`，可用 `GRADLE_BIN` 覆盖；`aapt` 会自动在 SDK 的 build-tools 里找，也可用 `AAPT` 指定。

## 数据与隐私

所有业务数据只存应用私有目录，不上传，也没有统计或广告 SDK。填写第三方模型接口后，对话内容会发往你自己填的服务商，Key 只存在本机。设置里的「清除全部数据」可以清掉角色、会话、记忆、日记和缓存，保留接口设置与主题。

用到的权限：相册（换头像、发图、备份）、麦克风（语音输入与克隆样本）、通知与自启动（定时主动消息）、前台服务（QQ 机器人保活）。均有对应关闭入口，拒绝后其余功能照常用。

## 说明

角色回复、图片和语音都由 AI 生成，内容请自行判断；不做医疗或心理咨询用途，不面向未成年人。发现 bug 或有安全问题可以开 Issue，涉及未被修复的漏洞请不要在公开 Issue 里贴细节。

dock 的透镜效果用了 [Liquid-Glass-Android](https://github.com/QWEA0/Liquid-Glass-Android)（MIT，Copyright 2025-2026 pandadog），图标几何来自 [Lucide](https://lucide.dev)（ISC）。其余代码按 Apache-2.0 发布，见 [LICENSE](LICENSE)。
