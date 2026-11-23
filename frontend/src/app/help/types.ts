/** How to use one screen: what it is for, who uses it, and its main tasks step by step. **text** is shown bold. */
export interface PageHelp {
  purpose: string
  who?: string
  tasks: { title: string; steps: string[] }[]
  /** Reference lists shown after the tasks, e.g. what other modules post automatically. */
  sections?: { title: string; intro?: string; items: string[] }[]
  tips?: string[]
}
