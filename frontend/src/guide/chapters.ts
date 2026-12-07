import type { ComponentType } from 'react'
import { DailyLogin, GettingStarted, WaysToUse, WhatItDoes } from './content/basics'
import { DashboardOrdersHistory, Instagram, Positions, Settings, Signals, Telegram } from './content/trading'
import { Faq, PrivacySecurity, Risks } from './content/safety'

export type Part = 'Get started' | 'Use the app' | 'Stay safe'

export interface Chapter {
  slug: string
  title: string
  summary: string
  part: Part
  minutes: number
  Body: ComponentType
}

export const PARTS: Part[] = ['Get started', 'Use the app', 'Stay safe']

export const CHAPTERS: Chapter[] = [
  { slug: 'what-it-does', part: 'Get started', minutes: 3, Body: WhatItDoes,
    title: 'What Breakout does', summary: 'How a signal becomes a trade, and the words you will see.' },
  { slug: 'ways-to-use', part: 'Get started', minutes: 4, Body: WaysToUse,
    title: 'Ways to use Breakout', summary: 'Research only, trading journal, or fully automated — with or without Zerodha.' },
  { slug: 'getting-started', part: 'Get started', minutes: 4, Body: GettingStarted,
    title: 'Getting started', summary: 'Sign in, connect Telegram and Zerodha, and pick safe settings.' },
  { slug: 'daily-login', part: 'Get started', minutes: 2, Body: DailyLogin,
    title: 'The daily morning login', summary: 'Why Zerodha needs you every trading morning, and what happens if you forget.' },
  { slug: 'signals', part: 'Use the app', minutes: 3, Body: Signals,
    title: 'Signals', summary: 'Where ideas come from, how they are ranked, and the actions on each row.' },
  { slug: 'instagram', part: 'Use the app', minutes: 3, Body: Instagram,
    title: 'Instagram signals', summary: 'Import Breakout Desk setups, add them to signals, and automate it.' },
  { slug: 'positions', part: 'Use the app', minutes: 3, Body: Positions,
    title: 'Managing positions', summary: 'Close, adjust, record trades made in Kite, partial profits and near-stop alerts.' },
  { slug: 'dashboard-orders-history', part: 'Use the app', minutes: 3, Body: DashboardOrdersHistory,
    title: 'Dashboard, Orders and History', summary: 'Your day at a glance, the order trail, and whether it is all working.' },
  { slug: 'settings', part: 'Use the app', minutes: 3, Body: Settings,
    title: 'Settings', summary: 'Limits, position sizing, automation switches, connections and appearance.' },
  { slug: 'telegram', part: 'Use the app', minutes: 1, Body: Telegram,
    title: 'Telegram alerts', summary: 'The messages you will get and the commands you can send.' },
  { slug: 'privacy-security', part: 'Stay safe', minutes: 7, Body: PrivacySecurity,
    title: 'Privacy, data residency & security', summary: 'What is stored, where it lives, how it is protected, and what you should do.' },
  { slug: 'risks', part: 'Stay safe', minutes: 2, Body: Risks,
    title: 'Risks and what to do', summary: 'What can go wrong with automated trading and how to protect yourself.' },
  { slug: 'faq', part: 'Stay safe', minutes: 2, Body: Faq,
    title: 'FAQ and quick reference', summary: 'Answers to common problems and a one-screen cheat sheet.' },
]

export const PDF_URL = '/guide-assets/Breakout_User_Guide.pdf'

export function findChapter(slug: string | undefined): Chapter | undefined {
  return CHAPTERS.find(c => c.slug === slug)
}
