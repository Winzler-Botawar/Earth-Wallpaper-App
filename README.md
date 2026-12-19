# 地球动态壁纸 · Godot

应用名为 Earth Wallpaper，Android 包名为 `studio.earth.godot`，当前版本为 `v0.1`（versionCode 62）。在 Godot 4.4.1 编辑器里打开 `world/project.godot`。电脑预览支持左键绕地球拖动、滚轮缩放、右键转动观察方向，使用随包地球、星图和云底图。完整的传感器、瓦片流送、实时天气和系统壁纸入口在 Android 应用里。

## 构建

需要 JDK 21、Android SDK 36、Godot 4.4.1 和 Git LFS。工程包含官方 Godot Android AAR 和 Gradle Wrapper。克隆后运行 `git lfs install` 和 `git lfs pull`，下载构建所需的二进制资源。

在根目录创建不提交到 Git 的 `local.properties`，填写本机 SDK 路径，例如 `sdk.dir=D:/AndroidAPK`。将环境变量 `GODOT_EDITOR` 指向 Godot 控制台可执行文件。本机默认编辑器路径为 `D:/Godot/Godot_v4.4.1-stable_win64_console.exe`。

调试构建运行 `.\gradlew.bat :app:assembleDebug`。发布构建需将已有上传密钥安全迁移到 `signing/earth-wallpaper-upload.jks`，并将 `signing.properties.example` 复制为 `signing.properties`，在本机填写密码。密钥和密码文件均已排除提交。后续更新继续使用同一上传密钥。

发布 App Bundle 运行 .\gradlew.bat :app:bundleRelease，输出为 app/build/outputs/bundle/release/app-release.aab。

隐私政策页面位于 privacy-policy.html。启用 GitHub Pages 后，可使用
https://winzler-botawar.github.io/Earth-Wallpaper-App/privacy-policy.html 作为 Google Play 的隐私政策网址。

## 渲染与数据

Android 交互预览由 Godot 的 GLES 3 兼容渲染器绘制，GPU 通过视线与球面地形高度场的交点计算可见表面。地形本身参与光照、近地遮蔽和云影。原版的中空三角网格加速通道和独立辉光后处理尚未移植。地表发光、夜间大气散射、太阳光晕和海面反射直接在地球材质中计算。

`world/earth_common.gdshaderinc` 实现大气、海水、地形和体积云。自动画质在低空使用单独的 Godot 视口计算云的颜色、透明度和地形深度，再按深度合成。手动全分辨率和静态壁纸截图直接逐像素计算云。Android 端把按屏幕范围加载的地表、海岸线、高程、昼夜影像和卫星云图上传到同一 GLES 上下文，避免逐帧传输整幅画面。全球底图为 8K，星空为 16K，中低空沿用 800 块 Blue Marble 和可见范围卫星瓦片。地表和天气数据来源见 `app/src/main/assets/licenses`。

全球地形跳步使用随包的 `terrain-bounds-v1.bin`。更新 `geography.bin` 或 `everest.bin` 后，运行 `python tools/build_terrain_bounds.py` 重新生成。流式加载的高清高程页会把实际采样高度补充到内存中的查找表。

Android 交互预览的大气以半宽、半高计算，再根据地形深度合成。日照侧使用 `air-scattering-v1.bin` 中预积分的瑞利散射、气溶胶散射和光学厚度，通过视线两端的差值计算地形之前的有限路径。夜间、短距离和贴近地平线的路径保留直接积分。查找表占约 13.5 MiB 显存，修改散射参数后运行 `python tools/build_air_scattering.py` 重新生成。原生系统壁纸和截图渲染继续使用直接积分。

## 天气服务

定位绿点和天气均可免费使用。应用仅在启用天气时将四舍五入到两位小数的经纬度发给 Cloudflare Worker，由 Worker 请求 WeatherAPI.com。网关代码在 `tools/weather_gateway.mjs`，上游密钥存放在 Worker 的 `WEATHER_API_KEY` Secret 中。天气暂不可用时，壁纸仍可继续渲染。 [WeatherAPI.com 条款](https://www.weatherapi.com/terms.aspx)

## 系统壁纸

设置菜单支持实时动态壁纸、单张静态壁纸和每半小时更新。Godot 预览截图读取不含安卓控件的视口。系统 WallpaperService 和后台 JobService 使用原生 EGL 表面，构建时从同一份 Godot 地球材质生成 GLES 程序。位置点、温度和图标在材质中绘制。半小时更新等待可见数据就绪，已有壁纸被其他应用替换时终止旧任务。Android 系统可以推迟定时作业。

## 真机对照

用 `python tools/presented_frames.py --serial <设备序列号> --package <包名>` 对已打开的静止场景采样。Godot 可从正常预览 Activity 复现场景，例如 `adb shell am start -S -n studio.earth.godot/studio.earth.filament.GodotEarthActivity --es earth_scene mountain --ez adaptive false`。场景参数支持 day、night、mountain。此入口为独立测试视角，常规启动时恢复用户保存的视角。基准表见 `benchmarks.csv`。

