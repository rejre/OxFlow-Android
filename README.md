# OxFlow Android

OxFlow 安卓版开源发布。手机上下载视频和声音，纯净、无广告、无统计，装上就能用。

**下载**：[最新版 APK](https://github.com/rejre/OxFlow-Android/releases/latest)

## 功能

- 粘贴或分享链接即可解析，支持 YouTube / X / Instagram / TikTok / B站等主流站点
- 视频画质可选，也可以只下载声音（MP3）
- 下载队列多任务，每行显示百分比、速度和剩余时间
- 暂停、断点续传、完成通知、历史记录
- 保存到相册或下载目录可选
- 深浅主题、中英切换
- 需登录才能看的内容，可导入 cookies.txt（只存本机，不收集密码）
- 直链文件可直接下载；引擎可一键更新

权限只有网络和通知。arm64 机型（Pixel 等主流手机），Android 8+。

## 说明

- 本仓为 OxFlow 安卓版，GPL-3.0 开源（见 [LICENSE](LICENSE)）。
- OxFlow Mac 版是另一款专有软件，免费下载、源码不公开：https://github.com/rejre/OxFlow
- 请只下载你有权保存的内容，遵守各站点条款与当地法律。

## 构建

```bash
bash build.sh 1.0.1 2
```

无 Gradle，aapt2 + javac + d8 + apksigner；依赖构建时自动拉取。签名用你自己的 keystore（首次构建自动生成，勿提交进仓）。
