export type VersionToken =
  | "LIVE"
  | "DJ"
  | "REMIX"
  | "INSTRUMENTAL"
  | "COVER"
  | "SPEED"
  | "RE_RECORDED";

export type NormalizedTrackTitle = {
  raw: string;
  baseTitle: string;
  versionTokens: Set<VersionToken>;
  isShortTitle: boolean;
  featuredArtists: Set<string>;
  partNumberTokens: Set<string>;
  lowConfidenceCore: string | null;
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

const SEGMENT_FEAT_REGEX = /^(?:feat\.?|ft\.?|featuring)\s+(.+)$/i;
const TRAILING_FEAT_REGEX = /(?:\s+|-)(?:feat\.?|ft\.?|featuring)\s+(.+)$/i;
const PART_VOL_REGEX = /\b(part|pt|vol)\.?\s*(\d+)\b/gi;

const LIVE_REGEX = /(?:^|\b)live(?:\b|$)|现场|演唱會|演唱会|concert/i;
const DJ_REGEX = /(?:^|\b)dj(?:\b|$)|电音版|慢摇|串烧/i;
const REMIX_REGEX = /(?:^|\b)remix(?:\b|$)|混音|重混/i;
const INSTRUMENTAL_REGEX = /伴奏|纯音乐|消音|(?:^|\b)(?:instrumental|inst|off\s*vocal|karaoke|ktv)(?:\b|$)/i;
const COVER_REGEX = /翻唱|(?:^|\b)cover(?:\b|$)/i;
const SPEED_REGEX = /加速版?|慢速版?|倍速|(?:^|\b)(?:speed\s*up|sped\s*up|slowed|nightcore)(?:\b|$)/i;
const RE_RECORDED_REGEX = /重录|新版|(?:^|\b)(?:re-?recorded|taylor'?s\s+version)(?:\b|$)/i;

const TRAILING_VERSION_REGEX =
  /(?:\s+|-)(?:live|dj|remix|instrumental|inst|off\s*vocal|cover|speed\s*up|sped\s*up|slowed|nightcore|re-?recorded|现场|演唱会|混音|伴奏|纯音乐|翻唱|加速版?|慢速版?|重录)\s*$/i;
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

const ARTIST_SPLIT_REGEX = /\s*(?:\/|、|,|，|;|&|×|\bfeat\.?\b|\bft\.?\b|\bfeaturing\b|\bwith\b|\band\b|\bx\b)\s*/i;

function isCjkChar(ch: string): boolean {
  const code = ch.codePointAt(0) ?? 0;
  return (code >= 0x4e00 && code <= 0x9fff) || (code >= 0x3400 && code <= 0x4dbf);
}

function isHangulChar(ch: string): boolean {
  const code = ch.codePointAt(0) ?? 0;
  return (
    (code >= 0xac00 && code <= 0xd7af) ||
    (code >= 0x1100 && code <= 0x11ff) ||
    (code >= 0x3130 && code <= 0x318f)
  );
}

function isKanaChar(ch: string): boolean {
  const code = ch.codePointAt(0) ?? 0;
  return (code >= 0x3040 && code <= 0x309f) || (code >= 0x30a0 && code <= 0x30ff);
}

function scriptFamiliesOf(text: string): Set<string> {
  const set = new Set<string>();
  for (const ch of text) {
    if (isHangulChar(ch)) set.add("hangul");
    else if (isCjkChar(ch)) set.add("cjk");
    else if (ch >= "a" && ch <= "z") set.add("latin");
    else if (isKanaChar(ch)) set.add("kana");
  }
  return set;
}

function setsOverlapOrEqual(a: Set<string>, b: Set<string>): boolean {
  if (a.size !== b.size) return false;
  for (const item of a) {
    if (!b.has(item)) return false;
  }
  return true;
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

  compactKey(normalizedText: string): string {
    return normalizedText.replace(/ /g, "").trim();
  }

  detectVersionTokens(text: string): Set<VersionToken> {
    const normalized = this.normalizeText(text);
    if (!normalized) return new Set();
    return this.detectVersionTokensNormalized(normalized);
  }

  extractPartTokens(text: string): Set<string> {
    const normalized = this.normalizeText(text);
    if (!normalized) return new Set();
    return this.extractPartTokensNormalized(normalized);
  }

  normalizeTitle(rawTitle: string): NormalizedTrackTitle {
    const normalized = this.normalizeText(rawTitle);
    const foundTokens = new Set<VersionToken>();
    const foundParts = new Set<string>();
    const foundFeatured = new Set<string>();
    let hasCrossScriptUnknownBracket = false;

    const withoutBrackets = normalized.replace(BRACKET_REGEX, (_match, innerRaw: string) => {
      const inner = (innerRaw ?? "").trim();
      const featMatch = SEGMENT_FEAT_REGEX.exec(inner);
      if (featMatch?.[1]) {
        for (const a of this.normalizeArtists(featMatch[1].trim())) foundFeatured.add(a);
        return " ";
      }
      const bracketTokens = this.detectVersionTokensNormalized(inner);
      const bracketParts = this.extractPartTokensNormalized(inner);
      for (const p of bracketParts) foundParts.add(p);
      if (bracketTokens.size > 0 || bracketParts.size > 0) {
        for (const t of bracketTokens) foundTokens.add(t);
        return " ";
      }
      if (this.isNeutralBracketText(inner)) {
        return " ";
      }
      hasCrossScriptUnknownBracket = true;
      return ` ${inner} `;
    });

    let mainWithoutFeat = withoutBrackets;
    const trailingFeatMatch = TRAILING_FEAT_REGEX.exec(mainWithoutFeat);
    if (trailingFeatMatch && typeof trailingFeatMatch.index === "number") {
      const featSeg = (trailingFeatMatch[1] ?? "").trim();
      if (featSeg) {
        for (const a of this.normalizeArtists(featSeg)) foundFeatured.add(a);
      }
      mainWithoutFeat = mainWithoutFeat.slice(0, trailingFeatMatch.index);
    }

    const tokensFromMain = this.detectVersionTokensNormalized(mainWithoutFeat);
    for (const t of tokensFromMain) foundTokens.add(t);
    for (const p of this.extractPartTokensNormalized(mainWithoutFeat)) foundParts.add(p);

    let base = mainWithoutFeat;
    if (tokensFromMain.size > 0) {
      base = base.replace(TRAILING_VERSION_REGEX, " ");
    }
    base = base.replace(NEUTRAL_TRAILING_REGEX, " ");
    base = base
      .replace(PUNCT_AND_SPACE_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim();

    const lowConfidenceCore = hasCrossScriptUnknownBracket
      ? this.computeLowConfidenceCore(normalized, base)
      : null;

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
      featuredArtists: foundFeatured,
      partNumberTokens: foundParts,
      lowConfidenceCore,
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

  normalizeArtistList(rawArtists: string[]): string[] {
    const result: string[] = [];
    const seen = new Set<string>();
    for (const raw of rawArtists) {
      for (const item of this.normalizeArtists(raw)) {
        if (!seen.has(item)) {
          seen.add(item);
          result.push(item);
        }
      }
    }
    return result;
  }

  extractFeaturedArtistsFromSuffix(suffix?: string | null): Set<string> {
    const normalized = suffix ? this.normalizeText(suffix) : "";
    if (!normalized) return new Set();
    const collected = new Set<string>();
    const withoutBrackets = normalized.replace(BRACKET_REGEX, (_m, innerRaw: string) => {
      const inner = (innerRaw ?? "").trim();
      const featMatch = SEGMENT_FEAT_REGEX.exec(inner);
      if (featMatch?.[1]) {
        for (const a of this.normalizeArtists(featMatch[1].trim())) collected.add(a);
      }
      return " ";
    });
    const plainMatch = SEGMENT_FEAT_REGEX.exec(withoutBrackets.trim());
    if (plainMatch?.[1]) {
      for (const a of this.normalizeArtists(plainMatch[1].trim())) collected.add(a);
    }
    return collected;
  }

  private computeLowConfidenceCore(normalized: string, fullBase: string): string | null {
    const mainOnly = normalized.replace(BRACKET_REGEX, " ");
    const mainWithoutFeat = mainOnly.replace(TRAILING_FEAT_REGEX, "");
    const stripped = mainWithoutFeat
      .replace(NEUTRAL_TRAILING_REGEX, " ")
      .replace(TRAILING_VERSION_REGEX, " ")
      .replace(PUNCT_AND_SPACE_REGEX, " ")
      .replace(MULTI_SPACE_REGEX, " ")
      .trim();
    if (!stripped || stripped === fullBase) return null;
    const compact = stripped.replace(/ /g, "");
    const chars = [...compact];
    const hasCjk = chars.some(isCjkChar);
    const isShort = chars.length === 0 ? true : hasCjk ? chars.length <= 2 : chars.length <= 3;
    if (isShort) return null;

    const mainScripts = scriptFamiliesOf(stripped);
    const bracketScripts = new Set<string>();
    let match: RegExpExecArray | null;
    const bracketScan = new RegExp(BRACKET_REGEX.source, "g");
    while ((match = bracketScan.exec(normalized)) !== null) {
      const inner = (match[1] ?? "").trim();
      if (
        !SEGMENT_FEAT_REGEX.test(inner) &&
        this.detectVersionTokensNormalized(inner).size === 0 &&
        this.extractPartTokensNormalized(inner).size === 0 &&
        !this.isNeutralBracketText(inner)
      ) {
        for (const s of scriptFamiliesOf(inner)) bracketScripts.add(s);
      }
    }
    const crossScript =
      mainScripts.size > 0 && bracketScripts.size > 0 && !setsOverlapOrEqual(mainScripts, bracketScripts);
    return crossScript ? stripped : null;
  }

  private detectVersionTokensNormalized(text: string): Set<VersionToken> {
    const tokens = new Set<VersionToken>();
    if (!text.trim()) return tokens;
    if (LIVE_REGEX.test(text)) tokens.add("LIVE");
    if (DJ_REGEX.test(text)) tokens.add("DJ");
    if (REMIX_REGEX.test(text)) tokens.add("REMIX");
    if (INSTRUMENTAL_REGEX.test(text)) tokens.add("INSTRUMENTAL");
    if (COVER_REGEX.test(text)) tokens.add("COVER");
    if (SPEED_REGEX.test(text)) tokens.add("SPEED");
    if (RE_RECORDED_REGEX.test(text)) tokens.add("RE_RECORDED");
    return tokens;
  }

  private extractPartTokensNormalized(text: string): Set<string> {
    const tokens = new Set<string>();
    if (!text.trim()) return tokens;
    const regex = new RegExp(PART_VOL_REGEX.source, "gi");
    let match: RegExpExecArray | null;
    while ((match = regex.exec(text)) !== null) {
      const kind = (match[1] ?? "").toLowerCase();
      const num = match[2] ?? "";
      const canonicalKind = kind.startsWith("v") ? "vol" : "part";
      if (num) tokens.add(`${canonicalKind}:${num}`);
    }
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
