# OxFlow Android

OxFlow 安卓版开源发布。手机上下载视频和声音，装上就能用。

**下载**：[最新版 APK](https://github.com/rejre/OxFlow-Android/releases/latest)

## 功能

- 粘贴或分享链接即可解析，支持 YouTube / X / Instagram / TikTok / B站 / 小红书（分享短链可直接粘贴）等主流站点
- 视频画质可选，也可以只下载声音（MP3）
- 下载队列多任务，每行显示百分比、速度和剩余时间
- 暂停、断点续传、完成通知、历史记录；记录左划删除、一键清空（只删记录，不删文件）
- 后台下载：切走或锁屏继续下，通知栏显进度，可暂停/继续/取消
- 保存到相册或下载目录可选
- 深浅主题、中英切换
- 环境光玻璃界面、下载百分比滚动、队列拖拽排序，动效可在设置关闭
- 直链文件可直接下载；引擎可一键更新

权限：网络、通知、后台下载前台服务。arm64 机型（Pixel 等主流手机），Android 8+。

## 说明

- 本仓为 OxFlow 安卓版，GPL-3.0 开源（见 [LICENSE](LICENSE)）。
- OxFlow Mac 版是另一款专有软件，免费下载、源码不公开：https://github.com/rejre/OxFlow
- 请只下载你有权保存的内容，遵守各站点条款与当地法律。

## 构建

```bash
bash build.sh 1.1.4 15
```

无 Gradle，aapt2 + javac + d8 + apksigner；依赖构建时自动拉取。签名用你自己的 keystore（首次构建自动生成，勿提交进仓）。
