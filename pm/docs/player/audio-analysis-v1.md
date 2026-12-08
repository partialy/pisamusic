# PM 音频分析 V1

## 运行机制

- Media3 AudioSink 旁路采集已被消费的 PCM，位于 DSP 之前，不使用麦克风、不额外解码、不修改播放缓冲区。
- 固定容量 SPSC RingBuffer，处理部分消费、重试、跨帧边界、溢出和流代次。无人订阅时停止采集与分析。
- 分析线程执行抗混叠重采样、加窗 FFT、波形、RMS/Peak、频段能量、瞬态、BPM 和节拍相位分析。FFT 失败时尽量保留波形，节奏算法失败不影响频谱。
- 以 AudioSink 的媒体播放时钟为准发布特征；Seek、切歌、暂停和过期时钟使旧帧失效。帧含流代次、歌曲标识、可用能力及有效最高频率。
- 连续过载时自动降级实际档位；保留用户选择的档位。设置本地持久化，不存储 PCM 和分析历史。

## 性能档位

| 档位 | 目标采样率 | FFT | Hop | 频谱段 | 发布目标 |
|---|---:|---:|---:|---:|---:|
| ECO | 16000 | 1024 | 256 | 32 | 20 Hz |
| BALANCED | 24000 | 2048 | 512 | 64 | 30 Hz |
| HIGH | 48000 | 4096 | 512 | 128 | 60 Hz |

实际采样率、频率覆盖和发布频率取决于音源、媒体时钟及设备负载。

## 调试页面

设置 → 实验室 → 音频分析。复用现有经典/焕新设置页面布局和控件，显示真实波形、频谱、能量、节奏、输入格式、采样与分析耗时、缓冲区压力、实际档位。支持性能档位和同步偏移（正值延后视觉）。离开页面或锁屏释放订阅。

## 后续主题接入

本期提供类型安全的协议，不修改现有主题渲染行为：

- AudioReactiveSource：标量特征与频谱。
- AudioReactiveConfig / AudioReactiveBinding：版本、白名单、数值范围、Attack/Release、置信度和冷却时间校验。
- AudioReactiveFrameProvider.Session：帧读取与按代次、序号去重的事件消费；不可见时 close。

渲染端检查 isValid、hasCapability；未知 BPM/相位为 null。连续量可自行插值，离散动画使用节拍/瞬态事件。不得执行主题提供的任意代码。

## 依赖与验证

FFT 使用 JTransforms，节奏核心参考 BeatSense（MIT），版权声明位于 assets/licenses。

在 pm 目录运行：
- `gradlew.bat :app:testDebugUnitTest --tests "cn.partialy.pm.audioanalysis.*" --tests "cn.partialy.pm.ui.settings.*"`
- `gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease`

AudioAnalysisDeviceTest 通过真实 Android Media3 / AudioTrack 播放生成的 WAV，检查频谱、波形、Seek 流代次、暂停失效及订阅释放。合成音频测试不代表所有曲风的 BPM 都准确；蓝牙链路延迟、不同设备长期性能仍需实测。
