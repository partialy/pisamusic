# Yixi 音频分析 V1

## 数据流与生命周期

- 唯一播放图谱保留：MediaElementSource → 输入总线 → Pitch → DSP / 干声 → 原 Analyser → Destination。新增分支从输入总线只读复制，不经过 DSP，不改变输出增益和现有 SpectrumVisualizer。
- AudioWorklet 优先，保留左右声道，每块 1024 样本，一块在途、一块待发，过载计数并丢弃，不无限排队。Worker（兼容时 Renderer）使用每声道固定 8192 样本 PCM 环、2048 Hann FFT、512 hop、原生 AudioContext 采样率；频谱按双声道功率合成，避免反相抵消。
- 核心采用固定版本 Meyda 5.6.3（MIT）和 @audio/beat 3.2.0（MIT）。Meyda 负责 FFT，保留 Hann 幅度校准、双声道功率合成、真实 RMS/Peak 与包络。复用频谱通量 ODF，调用 @audio/beat peakPick、combTempo、beatTrack，避免重复 FFT；每 500ms 更新 BPM/节拍网格，一帧前瞻确认起音。置信度为近期起音与节拍网格一致性，并非概率；未知 BPM 返回 null，静音后 2 秒清除。历史 12 秒且最多 2048 点。
- 首订阅开始采样，最后订阅、暂停、等待缓冲、Seek、切歌、低功耗、页面隐藏/卸载停止或重建分析状态；旧 Worklet 异步任务按代次拒绝。无订阅时不创建分析节点、定时器或环。
- Worklet 不可用/初始化超时/处理器异常时降级独立 AnalyserNode，每 20ms 提取新增时间窗；实验室可手动选择兼容模式，兼容模式单声道近似，丢失量估算且不提供精确传输延迟。控制仅本次应用运行有效。
- 播放链路、一起听、DSP、桌面歌词不受分析控制；不重新创建媒体源、不访问麦克风、不写盘、不上传。

## 页面与边界

设置 → 实验室 → 音频分析实验室（路由 /audio-analysis-lab）；设置中心 V2 注册表支持搜索并定位该入口，复用独立实验室页面与 src/components/audioAnalysis/AudioAnalysisLab.vue。Canvas 按最新分析帧绘制，发布节流约 30Hz，无独立动画循环。
当前 V1 固定分析参数，未实现 PM 的可选三档重采样、媒体时钟偏移补偿及主题绑定协议；时间轴使用采样相对时间，传输延迟非设备端到端延迟。节拍基于第三方梳状滤波与动态规划跟踪，不保证复杂节奏或半倍/双倍速音乐识别准确。多声道分析使用首两声道。

## 验证

- pnpm --dir yixi test:audio-analysis
- pnpm --dir yixi test:dsp
- pnpm --dir yixi test:theme
- pnpm --dir yixi build:t

真实歌曲、真实 Electron 音频输出、Seek/恢复及长时 CPU 实测需独立验收。

本次隔离验证：DSP 14 项、分析 13 项、主题 17 项通过；build:t 成功。隔离 Electron 48kHz 反相双声道 Worklet 采样收到 10 块，0 丢样、左右和误差 0、旁路输出峰值 0；此项不是正式应用全链路播放或窗口交互验收。

## 第三方算法与独立线程（2026-12-10）

- 默认在 Web Worker 内进行 FFT、ODF、BPM 和节拍分析；AudioWorklet ACK 在 Worker 完成后返回，最多一个计算任务在途，兼容采样过载丢弃并重置窗口。
- Worker 不可用、异常或单块超时 750ms 时使用同一算法的渲染线程后备，实验室显示实际线程；停止、切歌、Seek、低能耗时终止 Worker、拒绝旧回复。
- 不采用 Essentia.js：其 RhythmExtractor2013 依赖整曲统计且要求 44.1kHz，非实时方案；当前工作树未找到明确的项目级开源许可证，避免引入 AGPL 兼容性风险。
- 两个直接依赖锁定精确版本，分发许可声明位于 public/third-party-licenses/audio-analysis.txt；第三方不等同于真实歌曲准确率保证，滚动窗口可能出现半/双倍 BPM。

本次第三方迁移：隔离 Electron 37 运行正式构建的 Worker 资源，48kHz 反相立体声 120 BPM 合成序列识别为 120 BPM、655 分析帧、7 个节拍事件；实时 Worklet → Worker 750ms 采样 30 块、0 丢样、RMS 0.70667、1000Hz 对应第 43 频点。单块分析峰值 22.4ms（包含首次/估算开销，非长期 CPU 基准）。全应用真实歌曲、复杂曲目准确率和长时 CPU 尚未验证。
