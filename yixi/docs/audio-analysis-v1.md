# Yixi 音频分析 V1

## 数据流与生命周期

- 唯一播放图谱保留：MediaElementSource → 输入总线 → Pitch → DSP / 干声 → 原 Analyser → Destination。新增分支从输入总线只读复制，不经过 DSP，不改变输出增益和现有 SpectrumVisualizer。
- AudioWorklet 优先，保留左右声道，每块 1024 样本，一块在途、一块待发，过载计数并丢弃，不无限排队。Renderer 使用每声道固定 8192 样本 PCM 环、2048 Hann FFT、512 hop、原生 AudioContext 采样率；频谱按双声道功率合成，避免反相抵消。
- FFT、RMS/Peak、Attack/Release、正向对数谱通量、起音间隔投票、BPM 置信度及相位使用纯 TS；最近 12 秒且最多 2048 点的时间轴只保留特征。未知 BPM 返回 null。
- 首订阅开始采样，最后订阅、暂停、等待缓冲、Seek、切歌、低功耗、页面隐藏/卸载停止或重建分析状态；旧 Worklet 异步任务按代次拒绝。无订阅时不创建分析节点、定时器或环。
- Worklet 不可用/初始化超时/处理器异常时降级独立 AnalyserNode，每 20ms 提取新增时间窗；实验室可手动选择兼容模式，兼容模式单声道近似，丢失量估算且不提供精确传输延迟。控制仅本次应用运行有效。
- 播放链路、一起听、DSP、桌面歌词不受分析控制；不重新创建媒体源、不访问麦克风、不写盘、不上传。

## 页面与边界

设置 → 高级设置 → 音频分析实验室（路由 /audio-analysis-lab）；可复用组件 src/components/audioAnalysis/AudioAnalysisLab.vue 供设置中心 V2 挂载。Canvas 按最新分析帧绘制，发布节流约 30Hz，无独立动画循环。
当前 V1 固定分析参数，未实现 PM 的可选三档重采样、媒体时钟偏移补偿及主题绑定协议；时间轴使用采样相对时间，传输延迟非设备端到端延迟。节拍基于起音间隔投票，不保证复杂节奏或半倍/双倍速音乐识别准确。多声道分析使用首两声道。

## 验证

- pnpm --dir yixi test:audio-analysis
- pnpm --dir yixi test:dsp
- pnpm --dir yixi test:theme
- pnpm --dir yixi build:t

真实歌曲、真实 Electron 音频输出、Seek/恢复及长时 CPU 实测需独立验收。

本次隔离验证：DSP 14 项、分析 13 项、主题 17 项通过；build:t 成功。隔离 Electron 48kHz 反相双声道 Worklet 采样收到 10 块，0 丢样、左右和误差 0、旁路输出峰值 0；此项不是正式应用全链路播放或窗口交互验收。
