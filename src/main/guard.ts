import type { GuardState } from '../shared/types'

/**
 * 时间守卫：预算 → 剩 5 分钟提醒 → 到点软停 → 延长需理由，连续 2 次后硬停。
 * 提醒节奏由渲染层按 deadline 本地计时；这里只持有权威状态。
 */
export class Guard {
  private deadline = 0
  private reminderAt = 0
  private extends = 0
  private startedAt = 0

  start(minutes: number): GuardState {
    this.startedAt = Date.now()
    this.deadline = this.startedAt + Math.max(5, minutes) * 60_000
    this.reminderAt = this.deadline - 5 * 60_000
    this.extends = 0
    return this.state()
  }

  state(): GuardState {
    return {
      active: this.deadline > 0,
      deadline: this.deadline,
      reminderAt: this.reminderAt,
      extends: this.extends,
      hardStop: this.extends >= 2
    }
  }

  extend(): GuardState {
    if (this.extends >= 2) return this.state()
    this.extends++
    this.deadline += 10 * 60_000
    this.reminderAt = this.deadline - 5 * 60_000
    return this.state()
  }

  /** 修改当前会话的预算：按已流逝时间重算截止时间（会话未开始则忽略） */
  resize(minutes: number): GuardState {
    if (this.deadline <= 0) return this.state()
    this.deadline = this.startedAt + Math.max(5, minutes) * 60_000
    this.reminderAt = this.deadline - 5 * 60_000
    return this.state()
  }

  end(): GuardState {
    this.deadline = 0
    return this.state()
  }

  elapsedMinutes(): number {
    return this.startedAt ? Math.round((Date.now() - this.startedAt) / 60_000) : 0
  }
}
