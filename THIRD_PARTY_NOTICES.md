# Third-Party Notices / 第三方声明

OxFlow Android 本体以 GPL-3.0 发布（见 LICENSE）。它包含或依赖以下第三方组件，各按其原许可：

| 组件 | 版本 | 许可 | 来源 |
|---|---|---|---|
| youtubedl-android (library / ffmpeg / common) | 0.18.1 | GPL-3.0 | https://github.com/yausername/youtubedl-android （Maven Central: io.github.junkfood02.youtubedl-android） |
| yt-dlp（app/res/raw/ytdlp 及引擎内副本） | 2025.11.12 | Unlicense | https://github.com/yt-dlp/yt-dlp |
| Python（引擎内嵌） | 3.x | PSF License | https://www.python.org |
| FFmpeg（引擎内嵌） | — | LGPL-2.1-or-later / GPL（按构建配置） | https://ffmpeg.org |
| Kotlin stdlib | 1.7.22 | Apache-2.0 | https://kotlinlang.org |
| Jackson (core / databind / annotations) | 2.11.1 | Apache-2.0 | https://github.com/FasterXML/jackson |
| Apache Commons IO | 2.5 | Apache-2.0 | https://commons.apache.org/proper/commons-io/ |

依赖二进制（.aar/.jar）不随源码仓分发，`build.sh` 构建时从 Maven Central 拉取对应版本。对应源码可从上表来源获取；youtubedl-android 的对应源码在其 GitHub 仓库，yt-dlp 源码在其 GitHub 仓库。

说明：OxFlow Mac 版是另一款专有软件，不在本仓许可范围内；本仓只覆盖 OxFlow Android。
