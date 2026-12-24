/** 页面模式：search = 隐藏抓取；player = 净化播放；browse = 全放行（验证 / 点选 / 登录） */
export type PageMode = 'search' | 'player' | 'browse'

/** 一份选择器配置描述"怎样从一个搜索结果页抽出结构化结果"。自定义源只需要填这些。 */
export interface SourceSelectors {
  card: string
  title?: string
  author?: string
  duration?: string
  link?: string
  desc?: string
  date?: string
}

export interface SourceConfig {
  id: string
  kind: 'builtin' | 'custom'
  name: string
  enabled: boolean
  /** 搜索 URL 模板：{q} 为搜索词；{tids} 为可选分区参数段（如 "&tids=36"），无则为空 */
  entry: string
  selectors: SourceSelectors
  /** 结果链接必须匹配的正则；同时用于判定"这是可打开的内容页" */
  linkMustMatch?: string
  /** 播放模式下允许导航到的 URL 正则；缺省为 entry 所在域名 */
  allowedUrls?: string[]
  partition?: string
  blockedRequests?: string[]
  challengePatterns?: string[]
  playerHide?: string[]
  playerRemove?: string[]
  playerCss?: string
  loginCookie?: string
  loginUrl?: string
  authUrls?: string[]
  navUrl?: string
  tidsOptions?: Record<string, number | null>
}

export interface SearchItem {
  source: string
  sourceName: string
  id: string
  url: string
  title: string
  author: string
  duration: string
  desc?: string
  cover?: string
  plays?: string
  date?: string
  score?: number
  reason?: string
  /** 关键词降权后的权重（0-100） */
  weight?: number
  keywordHits?: string[]
  hidden?: boolean
  hideReason?: string
}

export interface SourceSearchResult {
  source: string
  name: string
  ok: boolean
  count: number
  challenge?: boolean
  error?: string
}

export interface SearchResult {
  items: SearchItem[]
  hiddenCount: number
  llm: boolean
  sources: SourceSearchResult[]
}

export interface PlayerMeta {
  source: string
  id: string
  url: string
  title: string
  author: string
  desc?: string
}

export interface PlayerState {
  currentTime: number
  duration: number
  paused: boolean
}

export interface LLMSettings {
  baseUrl: string
  model: string
  modelVision: string
  modelFilter: string
  filterEnabled: boolean
}

export interface Settings {
  llm: LLMSettings
  budgetMinutes: number
  /** 按分区管理的过滤规则（分区含 B站 tids + 关键词标签） */
  partitions: PartitionConfig[]
  /** 参与搜索的分区（可多选） */
  activePartitions: string[]
  /** 过滤模式：strict = 只保留所选 B站 分区；loose = 不限分区，仅用关键词 */
  filterMode: SearchMode
  /** 搜索结果排序：综合 / 最新 / 最多播放 */
  order: SearchOrder
  /** 问答面板的快捷按钮（用户可自定义） */
  quickActions: QuickAction[]
  /** 更新源：JSON 地址 {version, url, notes}，留空则用 GitHub Releases API */
  updateFeed: string
}

export type SearchOrder = 'totalrank' | 'pubdate' | 'click'

export type SearchMode = 'strict' | 'loose'

export interface PartitionConfig {
  id: string
  name: string
  /** B站分区 id，null = 不限 */
  tids: number | null
  /** 该分区的关键词黑名单（命中即大幅降权） */
  keywords: string[]
}

export interface QuickAction {
  label: string
  prompt: string
  /** send=直接发送；insert=填入输入框等用户补充；image=截图提问 */
  mode: 'send' | 'insert' | 'image'
}

export interface AccountStatus {
  loggedIn: boolean
  nickname?: string
}

export interface AppState {
  settings: Settings
  /** 应用版本号 */
  version: string
  hasKey: boolean
  keyMasked: string
  accounts: Record<string, AccountStatus>
  overrides: Record<string, string[]>
  recent: string[]
}

export interface ChatMessage {
  id: string
  role: 'user' | 'assistant'
  mode: 'vision' | 'text'
  content: string
  atSec?: number
  createdAt: number
}

export interface IntentCard {
  query: string
  goal?: string
  createdAt: number
}

export interface AskRequest {
  question: string
  withImage: boolean
}

export interface GuardState {
  active: boolean
  deadline: number
  reminderAt: number
  extends: number
  hardStop: boolean
}

export type ViewEvent =
  | { type: 'navigated'; source: string; url: string; challenge: boolean }
  | { type: 'open-video'; source: string; url: string }
  | { type: 'blocked'; source: string; url: string }
  | { type: 'meta'; source: string; meta: PlayerMeta }
  | { type: 'state'; source: string; state: PlayerState }
  | { type: 'fullscreen'; source: string; on: boolean }
  | { type: 'eplist'; source: string; title?: string; items: EplistItem[] }

export interface EplistItem {
  title: string
  url: string
  current: boolean
}

export interface SelectorGuess {
  card?: string
  title?: string
  link?: string
  author?: string
  duration?: string
}

export interface Feedback {
  source: string
  author: string
  title: string
  at: number
}
