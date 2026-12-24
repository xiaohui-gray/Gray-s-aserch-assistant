import { app, safeStorage } from 'electron'
import fs from 'node:fs'
import path from 'node:path'
import type { Feedback, PartitionConfig, SearchOrder, Settings, SourceConfig } from '../shared/types'
import { DEFAULT_BLACKLIST } from '../shared/blacklist'
import { BUILTIN_SOURCES } from '../shared/sources'

interface Persisted {
  settings: Settings
  sources: SourceConfig[]
  overrides: Record<string, string[]>
  feedback: Feedback[]
  recent: string[]
}

export const DEFAULT_PARTITIONS: PartitionConfig[] = [
  { id: 'all', name: '不限', tids: null, keywords: [...DEFAULT_BLACKLIST] },
  { id: 'knowledge', name: '知识区', tids: 36, keywords: [...DEFAULT_BLACKLIST] },
  { id: 'tech', name: '科技区', tids: 188, keywords: [...DEFAULT_BLACKLIST] }
]

export const DEFAULT_SETTINGS: Settings = {
  llm: {
    baseUrl: 'https://api.deepseek.com',
    model: 'deepseek-flash',
    modelVision: '',
    modelFilter: '',
    filterEnabled: true
  },
  budgetMinutes: 30,
  partitions: structuredClone(DEFAULT_PARTITIONS),
  activePartitions: ['knowledge'],
  filterMode: 'loose',
  order: 'totalrank',
  updateFeed: '',
  quickActions: [
    { label: '问画面', prompt: '请读出画面中的文字（板书、PPT、字幕），并用两三句话解释这段内容在讲什么。', mode: 'image' },
    { label: '解释这个概念', prompt: '解释一下这个概念：', mode: 'insert' },
    { label: '举个例子', prompt: '请用一个具体例子说明你上一条回答里的内容。', mode: 'send' }
  ]
}

function atomicWrite(file: string, content: string): void {
  fs.writeFileSync(file + '.tmp', content, 'utf8')
  fs.renameSync(file + '.tmp', file)
}

/** 内置源永远以代码里的配置为准（选择器可能更新），只保留用户的 enabled 开关；自定义源原样保存 */
function mergeSources(saved: SourceConfig[] | undefined): SourceConfig[] {
  const out: SourceConfig[] = BUILTIN_SOURCES.map((b) => {
    const s = saved?.find((x) => x.id === b.id)
    return s ? { ...b, enabled: s.enabled } : { ...b }
  })
  for (const s of saved ?? []) if (s.kind === 'custom' && !out.some((x) => x.id === s.id)) out.push(s)
  return out
}

/**
 * 本地存储：非敏感配置存 config.json（原子写），API Key 经系统保险箱（Windows DPAPI）加密后存 secrets.json。
 * MVP 用 JSON 文件；v1 换 SQLite 时此接口不变。
 */
export class Store {
  readonly dir: string
  private readonly file: string
  private readonly secretsFile: string
  data: Persisted
  private secrets: { llmApiKey: string }

  constructor() {
    this.dir = app.getPath('userData')
    fs.mkdirSync(this.dir, { recursive: true })
    this.file = path.join(this.dir, 'config.json')
    this.secretsFile = path.join(this.dir, 'secrets.json')
    this.data = this.load()
    this.secrets = this.loadSecrets()
  }

  private load(): Persisted {
    const base: Persisted = {
      settings: structuredClone(DEFAULT_SETTINGS),
      sources: structuredClone(BUILTIN_SOURCES),
      overrides: {},
      feedback: [],
      recent: []
    }
    try {
      if (!fs.existsSync(this.file)) return base
      const j = JSON.parse(fs.readFileSync(this.file, 'utf8')) as Partial<Persisted>
      const s = (j.settings ?? {}) as Partial<Settings> & {
        blacklist?: string[]
        tids?: Record<string, number | null>
        activePartition?: string
      }
      // 兼容旧版：旧的 blacklist / tids 迁移成分区结构
      let partitions: PartitionConfig[] | undefined = Array.isArray(s.partitions) ? s.partitions : undefined
      let active: string[] = Array.isArray(s.activePartitions)
        ? s.activePartitions.filter((x): x is string => typeof x === 'string')
        : []
      if (!partitions) {
        const kws = Array.isArray(s.blacklist) && s.blacklist.length ? s.blacklist : [...DEFAULT_BLACKLIST]
        partitions = DEFAULT_PARTITIONS.map((p) => ({ ...p, keywords: [...kws] }))
        const oldTids = s.tids?.bilibili
        const only = oldTids === 188 ? 'tech' : oldTids === 36 ? 'knowledge' : oldTids == null ? 'all' : 'knowledge'
        active = [only]
      }
      if (!active.length) active = [typeof s.activePartition === 'string' && s.activePartition ? s.activePartition : partitions[0]?.id ?? 'all']
      active = active.filter((id) => partitions!.some((p) => p.id === id))
      if (!active.length) active = [partitions[0]?.id ?? 'all']
      return {
        settings: {
          ...base.settings,
          llm: { ...base.settings.llm, ...(s.llm ?? {}) },
          budgetMinutes: typeof s.budgetMinutes === 'number' ? s.budgetMinutes : base.settings.budgetMinutes,
          partitions,
          activePartitions: active,
          filterMode: s.filterMode === 'strict' ? 'strict' : 'loose',
          order: (s.order as SearchOrder) ?? base.settings.order,
          quickActions: Array.isArray(s.quickActions) ? s.quickActions : base.settings.quickActions,
          updateFeed: typeof s.updateFeed === 'string' ? s.updateFeed : ''
        },
        sources: mergeSources(j.sources),
        overrides: j.overrides ?? {},
        feedback: j.feedback ?? [],
        recent: Array.isArray(j.recent) ? j.recent : []
      }
    } catch (err) {
      console.error('[store] config.json 解析失败，使用默认值', err)
      return base
    }
  }

  private loadSecrets(): { llmApiKey: string } {
    try {
      if (fs.existsSync(this.secretsFile)) return JSON.parse(fs.readFileSync(this.secretsFile, 'utf8'))
    } catch (err) {
      console.error('[store] secrets.json 解析失败', err)
    }
    return { llmApiKey: '' }
  }

  save(): void {
    atomicWrite(this.file, JSON.stringify(this.data, null, 2))
  }

  private saveSecrets(): void {
    atomicWrite(this.secretsFile, JSON.stringify(this.secrets))
  }

  getApiKey(): string {
    const v = this.secrets.llmApiKey
    if (!v) return ''
    if (v.startsWith('plain:')) return v.slice(6)
    try {
      return safeStorage.decryptString(Buffer.from(v, 'base64'))
    } catch {
      return ''
    }
  }

  setApiKey(key: string): void {
    const k = key.trim()
    if (!k) this.secrets.llmApiKey = ''
    else if (safeStorage.isEncryptionAvailable())
      this.secrets.llmApiKey = safeStorage.encryptString(k).toString('base64')
    else this.secrets.llmApiKey = 'plain:' + k
    this.saveSecrets()
  }

  maskKey(): string {
    const k = this.getApiKey()
    return k ? `${k.slice(0, 3)}…${k.slice(-4)}` : ''
  }

  updateSettings(patch: Partial<Settings>): void {
    const cur = this.data.settings
    this.data.settings = {
      ...cur,
      ...patch,
      llm: { ...cur.llm, ...(patch.llm ?? {}) },
      budgetMinutes: patch.budgetMinutes ?? cur.budgetMinutes,
      partitions: Array.isArray(patch.partitions) ? patch.partitions : cur.partitions,
      activePartitions: Array.isArray(patch.activePartitions) ? patch.activePartitions : cur.activePartitions,
      filterMode: patch.filterMode ?? cur.filterMode,
      order: patch.order ?? cur.order,
      quickActions: Array.isArray(patch.quickActions) ? patch.quickActions : cur.quickActions,
      updateFeed: typeof patch.updateFeed === 'string' ? patch.updateFeed : cur.updateFeed
    }
    this.save()
  }

  source(id: string): SourceConfig | undefined {
    return this.data.sources.find((s) => s.id === id)
  }

  upsertSource(src: SourceConfig): void {
    const i = this.data.sources.findIndex((s) => s.id === src.id)
    if (i >= 0) this.data.sources[i] = src
    else this.data.sources.push(src)
    this.save()
  }

  removeSource(id: string): void {
    this.data.sources = this.data.sources.filter((s) => !(s.id === id && s.kind === 'custom'))
    delete this.data.overrides[id]
    this.save()
  }

  /** 记录最近搜索（去重、最新在前、最多 10 条） */
  addRecent(query: string): void {
    const q = query.trim()
    if (!q) return
    this.data.recent = [q, ...this.data.recent.filter((x) => x !== q)].slice(0, 10)
    this.save()
  }

  clearRecent(): void {
    this.data.recent = []
    this.save()
  }
}
