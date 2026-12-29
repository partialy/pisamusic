import Foundation

/// 模拟歌词数据，覆盖全部示例曲目以便完整预览逐行高亮、译文/音译开关与纯歌词模式。
enum MockLyricsData {
    static func lyrics(for trackID: String) -> [LyricLine] {
        switch trackID {
        case "mock-01":
            return build(prefix: trackID, lines: [
                (0, "清晨的第一束光 落在窗边", "The first morning light rests upon the sill", nil),
                (14, "微风把昨晚的云 轻轻掀开", "A gentle breeze unfolds the clouds of last night", nil),
                (28, "穿过林间小路 听见树叶低语", "Through the woodland path, leaves whisper low", nil),
                (42, "耳机里这首歌 刚好唱到副歌", "Right on cue, this song arrives at its chorus", nil),
                (56, "咖啡冒着热气 时间慢慢走", "Steam curls from the cup as time slows down", nil),
                (70, "把昨天的烦恼 折进纸飞机", "Fold yesterday's worries into paper planes", nil),
                (85, "向着蔚蓝的天空 用力抛出去", "Let them sail across the clear blue sky", nil),
                (100, "每一步都踩在 轻盈的节拍上", "Every footstep falls upon a weightless beat", nil),
                (116, "阳光穿过玻璃 画出金色线条", "Sunlight draws fine golden threads through glass", nil),
                (132, "我们笑着出发 不急着问终点", "We set out smiling, leaving destinations for later", nil),
                (148, "这一刻的呼吸 都带着青草香", "Even this quiet breath carries the scent of grass", nil),
                (164, "晨光不会迟到 像温柔的约定", "Dawn never comes late, a promise softly kept", nil),
                (180, "把心里的歌 轻轻哼给风听", "Hum the melody in your heart to the passing wind", nil),
                (198, "愿今天所有的遇见 都刚好明亮", "May every meeting today shine just bright enough", nil),
                (212, "清晨的一束光 一直陪着你走", "That first beam of morning walks beside you", nil),
            ])
        case "mock-02":
            return build(prefix: trackID, lines: [
                (0, "街角的风铃 替我数着节奏", "Wind chimes on the corner keep my tempo", nil),
                (15, "影子被拉得很长 像老电影画面", "Shadows stretch out long like an old film reel", nil),
                (30, "在风中漫步 不用看目的地", "Drifting in the breeze with nowhere I must be", nil),
                (46, "转过下一个路口 也许会有惊喜", "Round the next bend, maybe wonder waits", nil),
                (62, "空气里飘着 烤面包和青橙的味道", "Warm bread and fresh citrus linger in the air", nil),
                (78, "脚步和心跳 慢慢对齐了节拍", "Footsteps and heartbeat settle into rhyme", nil),
                (94, "云朵替天空 换了柔和的滤镜", "Clouds slide a softer filter across the sky", nil),
                (112, "把手机调成静音 只听城市呼吸", "Set the phone aside and hear the city breathe", nil),
                (130, "这一路的光影 都被悄悄收藏", "Every passing light is gathered quietly", nil),
                (150, "等夕阳落下来 再和晚霞碰杯", "When sunset arrives, we'll toast the amber glow", nil),
                (170, "在风中漫步 世界变得好轻", "Walking through the wind, the world feels light", nil),
                (186, "只要你在身旁 哪里都是晴天", "Wherever you walk with me, the sky stays clear", nil),
            ])
        case "mock-03":
            return build(prefix: trackID, lines: [
                (0, "夜色慢慢落满 整条安静的街", "Nightfall softly fills the quiet avenue", "Yè sè màn màn luò mǎn zhěng tiáo ān jìng de jiē"),
                (18, "路灯把细雨 折成温柔的碎光", "Streetlamps scatter rain into soft silver sparks", "Lù dēng bǎ xì yǔ zhé chéng wēn róu de suì guāng"),
                (36, "抬头数着星光 像北岛寄来的信", "Counting stars like letters mailed from northern isles", "Tái tóu shǔ zhe xīng guāng xiàng běi dǎo jì lái de xìn"),
                (54, "每一颗都写着 没说完的心事", "Each one carries words left quietly unsaid", "Měi yì kē dōu xiě zhe méi shuō wán de xīn shì"),
                (72, "城市睡去以后 旋律反而更清晰", "Once the city sleeps, the melody grows clear", "Chéng shì shuì qù yǐ hòu xuán lǜ fǎn ér gèng qīng xī"),
                (92, "我们在银河下面 交换着耳语", "Beneath the Milky Way we trade soft whispers", "Wǒ men zài yín hé xià miàn jiāo huàn zhe ěr yǔ"),
                (112, "时间像潮水 退回最初的夜晚", "Time slips like the tide back to our first night", "Shí jiān xiàng cháo shuǐ tuì huí zuì chū de yè wǎn"),
                (134, "那些走散的光 原来都还在等", "All the scattered lights were waiting after all", "Nà xiē zǒu sàn de guāng yuán lái dōu hái zài děng"),
                (156, "如果黑夜太长 就把梦调亮一点", "If the night feels long, turn up the glow of dreams", "Rú guǒ hēi yè tài cháng jiù bǎ mèng tiáo liàng yì diǎn"),
                (178, "星光穿过窗棂 落在翻开的书页", "Starlight crosses the frame onto an open page", "Xīng guāng chuān guò chuāng líng luò zài fān kāi de shū yè"),
                (200, "晚安吧 远方所有的温柔", "Goodnight to every gentle soul afar", "Wǎn ān ba yuǎn fāng suǒ yǒu de wēn róu"),
                (224, "明天醒来 又是新的晴朗", "Tomorrow wakes to another clear horizon", "Míng tiān xǐng lái yòu shì xīn de qíng lǎng"),
            ])
        case "mock-04":
            return build(prefix: trackID, lines: [
                (0, "把闹钟往后调了 十五分钟", "Pushed the morning alarm fifteen minutes back", nil),
                (16, "看茶杯里的光 一圈一圈晃动", "Watching light ripple slowly in the teacup", nil),
                (34, "慢一点的时光 才听得见心声", "Only in slower hours can we hear the heart", nil),
                (52, "不必追赶每一班 急促的列车", "No need to chase every hurried train", nil),
                (72, "站台边的野花 也认真盛开着", "Wildflowers by the platform bloom without rush", nil),
                (94, "翻过一页旧笔记 笑当时的执着", "Turning an old page, smiling at past haste", nil),
                (118, "晚风穿过阳台 吹干了小情绪", "Evening wind clears small clouds from the balcony", nil),
                (142, "把今天交给夜晚 把明天交给光", "Hand today to the night, tomorrow to the dawn", nil),
                (168, "只要心里从容 脚步就不会慌", "With calm inside, no step goes astray", nil),
                (192, "慢一点 再慢一点 好风景都在路上", "A little slower—the best views wait along the way", nil),
            ])
        case "mock-05":
            return build(prefix: trackID, lines: [
                (0, "穿过厚厚云层 接收到你的讯号", "Through thick clouds, your signal finally lands", nil),
                (15, "带着海盐的气息 和一点点晴朗", "Carrying sea salt air and a trace of blue", nil),
                (31, "橘色的黄昏 铺满整个海岸线", "Tangerine dusk pours along the shoreline", nil),
                (47, "耳机里的鼓点 和浪花刚好合拍", "Drumbeats fall cleanly beside the rolling tide", nil),
                (64, "把坐标留在风里 等我们再次相遇", "Leave coordinates in the wind for our next hello", nil),
                (82, "电波穿过夜空 划出明亮的弧线", "Radio waves arc brightly across the night", nil),
                (100, "远方的城市 亮起熟悉的灯火", "A distant city lights familiar windows", nil),
                (120, "云端没有拥堵 只有自由的节拍", "No traffic in the clouds, only open rhythm", nil),
                (142, "跟着这股电流 轻轻离开地面", "Ride this quiet current slightly off the ground", nil),
                (164, "下次讯号响起 我一定第一时间听见", "Next time the signal rings, I'll hear it right away", nil),
            ])
        case "mock-06":
            return build(prefix: trackID, lines: [
                (0, "晚风轻轻 拂过发梢和衣角", "Evening breeze brushes hair and sleeve alike", nil),
                (18, "路边的吉他声 慢慢飘向远方", "A curbside guitar drifts down the lane", nil),
                (36, "天边的云被染成 温柔的珊瑚色", "Clouds along the horizon blush soft coral", nil),
                (56, "我们并肩走着 聊着无关紧要的话", "Walking side by side, talking of small things", nil),
                (76, "笑声落进暮色 变成了星光", "Laughter melts into dusk and turns to stars", nil),
                (98, "这一条下坡路 仿佛永远走不完", "This quiet downhill road feels endless", nil),
                (122, "汽水里的气泡 像今天的心情", "Bubbles in the soda mirror our bright mood", nil),
                (146, "如果夏夜有形状 大概就是此刻", "If summer nights had a shape, it would be now", nil),
                (172, "晚风轻轻 吹散了所有疲惫", "The gentle night wind carries weariness away", nil),
                (198, "明天还早 就先停在这个温柔傍晚", "Tomorrow can wait—stay in this soft evening", nil),
            ])
        case "mock-07":
            return build(prefix: trackID, lines: [
                (0, "画纸不必填满 留一点干净的白", "Leave the canvas breathing with quiet white space", nil),
                (17, "日子不必紧绷 留一点发呆的空", "Let the day breathe with moments to daydream", nil),
                (36, "雨滴敲在檐角 像轻柔的木琴", "Raindrops tap the eaves like a soft marimba", nil),
                (55, "泡一壶温热的茶 听唱片慢慢转", "Steep warm tea while the vinyl slowly spins", nil),
                (76, "没有必须完成的清单 也没有催促", "No urgent checklist, no clock pressing close", nil),
                (98, "窗外的树影 在墙上摇晃出诗意", "Tree shadows sway quiet poems across the wall", nil),
                (122, "学会放过自己 是最温柔的答案", "Being gentle with yourself is the softest answer", nil),
                (148, "给生活留白 才能装进新的光", "Leave space in life so fresh light can enter", nil),
                (176, "愿你在忙碌之间 总能听见自己", "Amidst the rush, may you still hear your own voice", nil),
            ])
        default:
            return build(prefix: trackID, lines: [
                (0, "周末的清晨 从不急着拉窗帘", "Weekend mornings never rush to pull the curtains", nil),
                (16, "阳光钻进被窝 把节奏调到轻快", "Sunbeams slip in and set an easy tempo", nil),
                (34, "唱机开始转动 气泡在杯口跳跃", "The turntable spins as bubbles dance the rim", nil),
                (52, "约上三两好友 去街角那家小店", "Meet a few close friends at the corner shop", nil),
                (72, "点一杯冰美式 聊一整天新鲜事", "Order iced coffee and trade stories for hours", nil),
                (94, "没有会议提醒 只有喜欢的歌单", "No calendar alerts, only favorite playlists", nil),
                (116, "傍晚去河边吹风 看霓虹点亮水面", "Stroll by the river as neon paints the water", nil),
                (140, "把快乐存进周末 慢慢花一整周", "Save this bright joy to spend through the week", nil),
                (158, "这就是属于我们的 轻松节奏", "This effortless groove belongs to us", nil),
            ])
        }
    }

    private static func build(
        prefix: String,
        lines: [(TimeInterval, String, String?, String?)]
    ) -> [LyricLine] {
        lines.enumerated().map { index, item in
            let words = prefix == "mock-01" ? demoWordTimings(text: item.1, start: item.0) : nil
            return LyricLine(
                id: "\(prefix)-\(index)",
                time: item.0,
                text: item.1,
                translation: item.2,
                romanization: item.3,
                words: words
            )
        }
    }

    private static func demoWordTimings(text: String, start: TimeInterval) -> [LyricWordTiming] {
        text.enumerated().map { index, character in
            LyricWordTiming(text: String(character), start: start + Double(index) * 0.23, duration: 0.23)
        }
    }
}
