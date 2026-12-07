export type VersionToken = "LIVE" | "DJ" | "REMIX" | "INSTRUMENTAL" | "COVER";

export type NormalizedTrackTitle = {
  raw: string;
  baseTitle: string;
  versionTokens: Set<VersionToken>;
  isShortTitle: boolean;
};

const TRADITIONAL_TO_SIMPLIFIED: Record<string, string> = {
  "體": "体", "麵": "面", "傑": "杰", "倫": "伦", "會": "会", "聽": "听",
  "愛": "爱", "戀": "恋", "夢": "梦", "風": "风", "雲": "云", "雨": "雨",
  "淚": "泪", "傷": "伤", "痛": "痛", "憶": "忆", "說": "说", "話": "话",
  "語": "语", "詞": "词", "聲": "声", "響": "响", "樂": "乐", "場": "场",
  "開": "开", "關": "关", "門": "门", "問": "问", "間": "间", "時": "时",
  "畫": "画", "書": "书", "寫": "写", "詩": "诗", "葉": "叶", "樹": "树",
  "藍": "蓝", "紅": "红", "黃": "黄", "綠": "绿", "銀": "银", "鑽": "钻",
  "陽": "阳", "島": "岛", "國": "国", "橋": "桥", "驛": "驿", "車": "车",
  "飛": "飞", "機": "机", "鳥": "鸟", "魚": "鱼", "龍": "龙", "鳳": "凤",
  "馬": "马", "鯨": "鲸", "貓": "猫", "鹽": "盐", "煙": "烟", "燈": "灯",
  "燭": "烛", "燼": "烬", "塵": "尘", "霧": "雾", "熱": "热", "歲": "岁",
  "曉": "晓", "鐘": "钟", "錶": "表", "鏡": "镜", "簾": "帘", "牆": "墙",
  "園": "园", "樓": "楼", "閣": "阁", "宮": "宫", "廟": "庙", "誰": "谁",
  "妳": "你", "們": "们", "這": "这", "裡": "里", "裏": "里", "邊": "边",
  "對": "对", "錯": "错", "虛": "虚", "實": "实", "滿": "满", "圓": "圆",
  "長": "长", "淺": "浅", "遠": "远", "遲": "迟", "舊": "旧", "壞": "坏",
  "醜": "丑", "惡": "恶", "懼": "惧", "驚": "惊", "憂": "忧", "記": "记",
  "覺": "觉", "來": "来", "歸": "归", "離": "离", "別": "别", "見": "见",
  "擁": "拥", "牽": "牵", "髮": "发", "臉": "脸", "答": "答", "應": "应",
  "許": "许", "願": "愿", "護": "护", "幫": "帮", "給": "给", "尋": "寻",
  "贏": "赢", "輸": "输", "戰": "战", "鬥": "斗", "爭": "争", "搶": "抢",
  "奪": "夺", "殺": "杀", "運": "运", "緣": "缘", "義": "义", "禮": "礼",
  "誠": "诚", "節": "节", "恥": "耻", "恆": "恒", "永": "永", "剎": "刹",
  "萬": "万", "億": "亿", "壹": "一", "貳": "二", "參": "三", "肆": "四",
  "伍": "五", "陸": "六", "柒": "七", "捌": "八", "玖": "九", "拾": "十",
  "兩": "两", "雙": "双", "單": "单", "獨": "独", "靜": "静", "鬧": "闹",
  "嘩": "哗", "亂": "乱", "齊": "齐", "純": "纯", "淨": "净", "濁": "浊",
  "滅": "灭", "燒": "烧", "飯": "饭", "雞": "鸡", "鴨": "鸭", "鵝": "鹅",
  "豬": "猪", "蟲": "虫", "龜": "龟", "鶴": "鹤", "鷹": "鹰", "鴉": "鸦",
  "鴿": "鸽", "鷗": "鸥", "鴻": "鸿", "鵬": "鹏", "鯤": "鲲", "鯊": "鲨",
  "蝦": "虾", "貝": "贝", "寶": "宝", "瑪": "玛", "瑙": "瑙", "琥": "琥",
  "珍": "珍", "貴": "贵", "賤": "贱", "貧": "贫", "窮": "穷", "達": "达",
  "斷": "断", "連": "连", "續": "续", "結": "结", "終": "终", "濤": "涛",
  "瀾": "澜", "湧": "涌", "潛": "潜", "戲": "戏", "劍": "剑",
  "槍": "枪", "將": "将", "帥": "帅", "兒": "儿", "孫": "孙", "親": "亲",
  "侶": "侣", "賓": "宾", "師": "师", "學": "学", "課": "课", "試": "试",
  "題": "题", "筆": "笔", "紙": "纸", "硯": "砚", "調": "调", "韻": "韵",
  "諧": "谐", "鳴": "鸣", "彈": "弹", "擊": "击", "鈴": "铃", "簫": "箫",
  "箏": "筝", "鋼": "钢", "鍵": "键", "盤": "盘", "譜": "谱",
  "專": "专", "輯": "辑", "錄": "录", "製": "制", "編": "编", "練": "练",
  "習": "习", "暉": "晖", "陳": "陈", "張": "张", "趙": "赵", "吳": "吴",
  "鄭": "郑", "劉": "刘", "楊": "杨", "鄧": "邓", "華": "华", "騰": "腾",
  "蘇": "苏", "東": "东", "粵": "粤", "閩": "闽", "灣": "湾",
};

function defaultTraditionalToSimplified(input: string): string {
  let out = "";
  for (const ch of input) {
    out += TRADITIONAL_TO_SIMPLIFIED[ch] ?? ch;
  }
  return out;
}

const BRACKET_REGEX = /[（(\[【]([^)）\]】]*)[)）\]】]/g;
const PUNCT_AND_SPACE_REGEX = /[^\p{L}\p{N}]+/gu;
const MULTI_SPACE_REGEX = /\s+/g;

const LIVE_REGEX = /(?:^|\b)live(?:\b|$)|现场|演唱會|演唱会|concert/i;
const DJ_REGEX = /(?:^|\b)dj(?:\b|$)|电音版|慢摇|串烧/i;
const REMIX_REGEX = /(?:^|\b)remix(?:\b|$)|混音|重混/i;
const INSTRUMENTAL_REGEX = /伴奏|纯音乐|消音|(?:^|\b)(?:instrumental|inst|off\s*vocal|karaoke|ktv)(?:\b|$)/i;
const COVER_REGEX = /翻唱|(?:^|\b)cover(?:\b|$)/i;

const TRAILING_VERSION_REGEX =
  /(?:\s+|-)(?:live|dj|remix|instrumental|inst|off\s*vocal|cover|现场|演唱会|混音|伴奏|纯音乐|翻唱)\s*$/i;
const NEUTRAL_TRAILING_REGEX =
  /(?:\s+|-)(?:专辑版|官方版|完整版|original(?:\s+mix)?|album\s+version)\s*$/i;

const NEUTRAL_BRACKET_WORDS = new Set([
  "专辑版",
  "官方版",
  "完整版",
  "高清",
  "无损",
  "hq",
  "sq",
  "original",
  "album version",
  "official",
]);

const ARTIST_SPLIT_REGEX = /\s*(?:\/|、|,|，|;|&|\bfeat\.?\b|\bft\.?\b|\bwith\b|\bx\b)\s*/i;

function isCjkChar(ch: string): boolean {
  const code = ch.codePointAt(0) ?? 0;
  return (code >= 0x4e00 && code <= 0x9fff) || (code >= 0x3400 && code <= 0x4dbf);
}

export class PlaybackSourceNormalizer {
  private readonly converter: (input: string) => string;

  constructor(converter: (input: string) => string = defaultTraditionalToSimplified) {
    this.converter = converter;
  }

  normalizeText(input: string): string {
    if (!input || !input.trim()) return "";
    const nfkc = input.normalize("NFKC");
    const simplified = this.converter(nfkc);
    return simplified.toLowerCase().trim();
  }

  cleanTokensText(input: string): string {
    const normalized = this.normalizeText(input);
    if (!normalized) return "";
    return normalized
      .replace(PUNCT_AND_SPACE_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim();
  }

  normalizeTitle(rawTitle: string): NormalizedTrackTitle {
    const normalized = this.normalizeText(rawTitle);
    const foundTokens = new Set<VersionToken>();

    const withoutBrackets = normalized.replace(BRACKET_REGEX, (_match, innerRaw: string) => {
      const inner = (innerRaw ?? "").trim();
      const bracketTokens = this.detectVersionTokens(inner);
      if (bracketTokens.size > 0) {
        for (const t of bracketTokens) foundTokens.add(t);
        return " ";
      }
      if (this.isNeutralBracketText(inner)) {
        return " ";
      }
      return ` ${inner} `;
    });

    const tokensFromMain = this.detectVersionTokens(withoutBrackets);
    for (const t of tokensFromMain) foundTokens.add(t);

    let base = withoutBrackets;
    if (tokensFromMain.size > 0) {
      base = base.replace(TRAILING_VERSION_REGEX, " ");
    }
    base = base.replace(NEUTRAL_TRAILING_REGEX, " ");
    base = base
      .replace(PUNCT_AND_SPACE_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim();

    const compact = base.replace(/ /g, "");
    const chars = [...compact];
    const hasCjk = chars.some(isCjkChar);
    const isShortTitle =
      chars.length === 0 ? true : hasCjk ? chars.length <= 2 : chars.length <= 3;

    return {
      raw: rawTitle,
      baseTitle: base,
      versionTokens: foundTokens,
      isShortTitle,
    };
  }

  normalizeArtists(rawArtist: string): Set<string> {
    const normalized = this.normalizeText(rawArtist);
    if (!normalized) return new Set();
    const protectedText = normalized.replace(/r&b/g, "__rnb_token__");
    const parts = protectedText.split(ARTIST_SPLIT_REGEX);
    const result = new Set<string>();
    for (const part of parts) {
      const restored = part.replace(/__rnb_token__/g, "r&b");
      const cleaned = restored
        .replace(PUNCT_AND_SPACE_REGEX, " ")
        .replace(MULTI_SPACE_REGEX, " ")
        .trim();
      if (cleaned) result.add(cleaned);
    }
    return result;
  }

  private detectVersionTokens(text: string): Set<VersionToken> {
    const tokens = new Set<VersionToken>();
    if (!text.trim()) return tokens;
    if (LIVE_REGEX.test(text)) tokens.add("LIVE");
    if (DJ_REGEX.test(text)) tokens.add("DJ");
    if (REMIX_REGEX.test(text)) tokens.add("REMIX");
    if (INSTRUMENTAL_REGEX.test(text)) tokens.add("INSTRUMENTAL");
    if (COVER_REGEX.test(text)) tokens.add("COVER");
    return tokens;
  }

  private isNeutralBracketText(inner: string): boolean {
    const compact = inner
      .replace(PUNCT_AND_SPACE_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim();
    return NEUTRAL_BRACKET_WORDS.has(compact);
  }
}
