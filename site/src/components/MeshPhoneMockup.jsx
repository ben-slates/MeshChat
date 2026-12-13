import { useEffect, useState } from 'react'
import { motion, AnimatePresence } from 'framer-motion'
import {
  Bluetooth,
  Check,
  CheckCheck,
  Fingerprint,
  Lock,
  Mic,
  Pause,
  Play,
  Send,
  ShieldCheck,
  Camera,
} from 'lucide-react'

const WAVE_BARS = [0.35, 0.72, 0.48, 0.92, 0.6, 0.42, 0.88, 0.96, 0.55, 0.78, 0.45, 0.85, 0.62, 0.38, 0.76, 0.52]

export function HeroPhoneMockup() {
  const [playingVoice, setPlayingVoice] = useState(false)
  const [voiceStep, setVoiceStep] = useState(5)

  useEffect(() => {
    if (!playingVoice) return
    const id = setInterval(() => {
      setVoiceStep((prev) => (prev >= WAVE_BARS.length ? 0 : prev + 1))
    }, 180)
    return () => clearInterval(id)
  }, [playingVoice])

  return (
    <div className="relative mx-auto w-full max-w-[330px]">
      {/* Floating Widget 1: Top-Right BLE Mesh Link */}
      <motion.div
        animate={{ y: [0, -8, 0] }}
        transition={{ duration: 4.5, repeat: Infinity, ease: 'easeInOut' }}
        className="glass-card absolute -right-4 top-10 z-20 hidden rounded-2xl px-3.5 py-2.5 shadow-2xl sm:flex items-center gap-2.5"
      >
        <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-cyan-500/20 text-cyan-300">
          <Bluetooth className="h-4 w-4" />
        </span>
        <div>
          <p className="text-[11px] font-semibold text-white">BLE Mesh • 2 Hops</p>
          <p className="text-[10px] text-emerald-400">Relay active (TTL 7)</p>
        </div>
      </motion.div>

      {/* Floating Widget 2: Bottom-Left E2E Crypto */}
      <motion.div
        animate={{ y: [0, 8, 0] }}
        transition={{ duration: 5.2, repeat: Infinity, ease: 'easeInOut', delay: 0.6 }}
        className="glass-card absolute -left-6 bottom-16 z-20 hidden rounded-2xl px-3.5 py-2.5 shadow-2xl sm:flex items-center gap-2.5"
      >
        <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-indigo-500/25 text-indigo-300">
          <ShieldCheck className="h-4 w-4" />
        </span>
        <div>
          <p className="text-[11px] font-semibold text-white">ChaCha20-Poly1305</p>
          <p className="text-[10px] text-slate-400">Relay nodes blind</p>
        </div>
      </motion.div>

      {/* Frameless Dark Smartphone */}
      <motion.div
        animate={{ y: [0, -6, 0] }}
        transition={{ duration: 6, repeat: Infinity, ease: 'easeInOut' }}
        className="relative overflow-hidden rounded-[2.6rem] border border-white/15 bg-[#0B141A] p-3 shadow-[0_30px_90px_-15px_rgba(99,102,241,0.4)]"
      >
        {/* Status Notch */}
        <div className="mx-auto mb-2 h-5 w-24 rounded-full bg-black/70 border border-white/5 flex items-center justify-center">
          <div className="h-1.5 w-1.5 rounded-full bg-cyan-400/80" />
        </div>

        {/* App TopBar */}
        <div className="flex items-center justify-between rounded-t-2xl bg-[#131E26] px-3 py-2.5 border-b border-white/5">
          <div className="flex min-w-0 flex-1 items-center gap-2">
            <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-indigo-500 to-cyan-400 text-xs font-bold text-white shadow">
              S
            </div>
            <div className="min-w-0">
              <p className="truncate text-xs font-semibold text-[#EDF2F4]">Samira</p>
              <p className="flex items-center gap-1 text-[9px] leading-tight text-[#8A9BA8]">
                <span className="h-1.5 w-1.5 shrink-0 rounded-full bg-[#00A884]" />
                <span className="truncate">Tap for contact info • 1 hop</span>
              </p>
            </div>
          </div>
          <span className="ml-1 shrink-0 whitespace-nowrap rounded-full bg-[#00A884]/15 px-1.5 py-0.5 text-[9px] font-medium text-[#00A884] sm:px-2 sm:text-[10px]">
            BLE E2EE
          </span>
        </div>

        {/* Chat Thread Body */}
        <div className="space-y-2.5 bg-[#0B141A] px-2.5 py-3 text-left">
          <div className="mx-auto flex w-fit max-w-full items-center gap-1.5 rounded-lg bg-[#18252E] px-2 py-1 text-[9px] text-[#8A9BA8] sm:px-2.5 sm:text-[9.5px]">
            <Lock className="h-2.5 w-2.5 text-amber-400" />
            Relay phones cannot decrypt this chat.
          </div>

          {/* Incoming text */}
          <div className="max-w-[82%] break-words rounded-2xl rounded-tl-sm bg-[#1E2B34] px-3 py-2 text-[11px] text-[#EDF2F4] sm:text-[11.5px]">
            <p>Signal is completely dead up here. Can you reach base camp?</p>
            <p className="mt-1 text-right text-[9px] text-[#8A9BA8]">Relayed (1h) • 21:14</p>
          </div>

          {/* Outgoing text with Blue Read Ticks */}
          <div className="ml-auto max-w-[84%] break-words rounded-2xl rounded-tr-sm bg-[#005C4B] px-3 py-2 text-[11px] text-[#EDF2F4] sm:text-[11.5px]">
            <p>Got it over Bluetooth! Forwarding route coordinates now.</p>
            <div className="mt-1 flex items-center justify-end gap-1 text-[9px] text-white/70">
              <span>Edited • 21:15</span>
              <CheckCheck className="h-3 w-3 text-[#53BDEB]" />
            </div>
          </div>

          {/* Interactive Voice Note Bubble */}
          <div className="max-w-[85%] rounded-2xl rounded-tl-sm bg-[#1E2B34] px-2.5 py-2">
            <div className="flex items-center gap-2.5">
              <button
                type="button"
                onClick={() => setPlayingVoice((v) => !v)}
                aria-label="Toggle sample voice note"
                className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full bg-[#00A884] text-white hover:brightness-110 transition"
              >
                {playingVoice ? <Pause className="h-3.5 w-3.5" /> : <Play className="h-3.5 w-3.5 ml-0.5" />}
              </button>
              <div className="flex-1">
                <div className="flex h-5 items-center gap-[2px]">
                  {WAVE_BARS.map((h, i) => (
                    <div
                      key={i}
                      style={{ height: `${Math.round(4 + h * 14)}px` }}
                      className={`flex-1 rounded-full transition-colors ${
                        i <= voiceStep ? 'bg-[#53BDEB]' : 'bg-white/30'
                      }`}
                    />
                  ))}
                </div>
                <p className="mt-0.5 text-[9px] text-[#8A9BA8]">
                  {playingVoice ? `0:0${Math.min(7, Math.floor(voiceStep / 2))} / 0:08` : '0:08 • Tap to preview'}
                </p>
              </div>
            </div>
          </div>

          {/* Outgoing delivered gray double-tick */}
          <div className="ml-auto max-w-[78%] rounded-2xl rounded-tr-sm bg-[#005C4B] px-3 py-1.5 text-[11px] text-[#EDF2F4]">
            <div className="flex items-center justify-between gap-3">
              <span>Photo (24 KB JPEG)</span>
              <div className="flex items-center gap-1 text-[9px] text-white/70">
                <span>21:16</span>
                <CheckCheck className="h-3 w-3 text-[#8A9BA8]" />
              </div>
            </div>
          </div>
        </div>

        {/* Bottom Composer Pill */}
        <div className="flex items-center gap-1.5 rounded-b-2xl bg-[#0E171E] px-2.5 py-2 border-t border-white/5">
          <div className="flex flex-1 items-center justify-between rounded-full bg-[#18252E] px-3 py-1.5 text-[11px] text-[#8A9BA8]">
            <span>Encrypted message...</span>
            <Camera className="h-3.5 w-3.5 text-[#8A9BA8]" />
          </div>
          <div className="flex h-8 w-8 items-center justify-center rounded-full bg-[#00A884] text-white">
            <Mic className="h-3.5 w-3.5" />
          </div>
        </div>
      </motion.div>
    </div>
  )
}

export function StepPhonePreview({ activeStep }) {
  return (
    <div className="relative mx-auto w-full max-w-[300px] rounded-[2.4rem] border border-white/15 bg-[#0B141A] p-3 shadow-[0_24px_70px_-12px_rgba(6,182,212,0.3)]">
      <div className="mx-auto mb-2.5 h-4 w-20 rounded-full bg-black/70 border border-white/5" />
      <AnimatePresence mode="wait">
        {activeStep === 0 && (
          <motion.div
            key="step0"
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -10 }}
            transition={{ duration: 0.25 }}
            className="flex h-[360px] flex-col items-center justify-center rounded-2xl bg-[#0B141A] px-4 text-center"
          >
            <div className="mb-3 flex h-14 w-14 items-center justify-center rounded-2xl bg-gradient-to-br from-indigo-500/25 to-cyan-500/25 border border-indigo-400/30 text-cyan-300">
              <Fingerprint className="h-7 w-7" />
            </div>
            <p className="font-display text-sm font-bold text-white">Local Keypair Identity</p>
            <p className="mt-1 text-[11px] text-[#8A9BA8]">
              Ed25519 + X25519 keys generated locally inside Rust & sealed in Android Keystore.
            </p>
            <div className="mt-4 w-full space-y-2 rounded-xl border border-white/10 bg-[#18252E] p-3 text-left text-[10px]">
              <div className="flex justify-between text-slate-300">
                <span>Display Name</span>
                <span className="font-semibold text-white">Nadia</span>
              </div>
              <div className="flex justify-between text-slate-300">
                <span>Internet Permission</span>
                <span className="font-semibold text-emerald-400">None</span>
              </div>
              <div className="flex justify-between text-slate-300">
                <span>App Lock</span>
                <span className="font-semibold text-cyan-300">Biometric Ready</span>
              </div>
            </div>
          </motion.div>
        )}

        {activeStep === 1 && (
          <motion.div
            key="step1"
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -10 }}
            transition={{ duration: 0.25 }}
            className="flex h-[360px] flex-col rounded-2xl bg-[#0B141A] p-3 text-left"
          >
            <div className="mb-3 flex items-center justify-between rounded-xl bg-[#131E26] px-3 py-2">
              <span className="text-xs font-bold text-white">Nearby BLE Mesh</span>
              <span className="text-[10px] text-emerald-400">Scanning</span>
            </div>
            <div className="space-y-2">
              {[
                { name: 'Tariq', hop: 'Direct Bluetooth • DP synced', badge: '0 hops', color: 'from-indigo-500 to-cyan-500' },
                { name: 'Maya', hop: 'Via 1 relay phone • E2EE', badge: '1 hop', color: 'from-emerald-500 to-teal-400' },
                { name: 'Omar', hop: 'Via 2 relay phones • E2EE', badge: '2 hops', color: 'from-violet-500 to-indigo-500' },
              ].map((p) => (
                <div key={p.name} className="flex items-center gap-2.5 rounded-xl border border-white/10 bg-[#18252E] p-2.5">
                  <div className={`flex h-9 w-9 items-center justify-center rounded-full bg-gradient-to-br ${p.color} text-xs font-bold text-white`}>
                    {p.name[0]}
                  </div>
                  <div className="flex-1 min-w-0">
                    <p className="text-xs font-semibold text-white truncate">{p.name}</p>
                    <p className="text-[10px] text-[#8A9BA8] truncate">{p.hop}</p>
                  </div>
                  <span className="rounded-full bg-white/10 px-2 py-0.5 text-[9px] text-cyan-300">{p.badge}</span>
                </div>
              ))}
            </div>
          </motion.div>
        )}

        {activeStep === 2 && (
          <motion.div
            key="step2"
            initial={{ opacity: 0, y: 10 }}
            animate={{ opacity: 1, y: 0 }}
            exit={{ opacity: 0, y: -10 }}
            transition={{ duration: 0.25 }}
            className="flex h-[360px] flex-col justify-between rounded-2xl bg-[#0B141A] p-3 text-left"
          >
            <div className="flex items-center gap-2 rounded-xl bg-[#131E26] px-3 py-2">
              <div className="flex h-7 w-7 items-center justify-center rounded-full bg-indigo-500 text-[11px] font-bold text-white">
                O
              </div>
              <div>
                <p className="text-xs font-semibold text-white">Omar</p>
                <p className="text-[9.5px] text-cyan-300">2 hops • ChaCha20-Poly1305</p>
              </div>
            </div>
            <div className="space-y-2 my-auto">
              <div className="ml-auto max-w-[85%] rounded-xl bg-[#005C4B] px-3 py-2 text-[11px] text-white">
                <p>Packet sent through 2 relay phones</p>
                <div className="mt-1 flex items-center justify-end gap-1 text-[9px] text-white/70">
                  <span>Delivered</span>
                  <CheckCheck className="h-3 w-3 text-[#8A9BA8]" />
                </div>
              </div>
              <div className="ml-auto max-w-[85%] rounded-xl bg-[#005C4B] px-3 py-2 text-[11px] text-white">
                <p>Read receipt confirmed!</p>
                <div className="mt-1 flex items-center justify-end gap-1 text-[9px] text-white/70">
                  <span>Read</span>
                  <CheckCheck className="h-3 w-3 text-[#53BDEB]" />
                </div>
              </div>
              <div className="max-w-[85%] rounded-xl bg-[#1E2B34] px-3 py-2 text-[11px] text-white">
                <p>Voice note + photo received intact.</p>
                <p className="mt-0.5 text-[9px] text-[#8A9BA8]">Relayed (2h)</p>
              </div>
            </div>
            <div className="flex items-center justify-between rounded-full bg-[#18252E] px-3 py-1.5 text-[10px] text-[#8A9BA8]">
              <span>Message saved in chats.enc</span>
              <Send className="h-3 w-3 text-[#00A884]" />
            </div>
          </motion.div>
        )}
      </AnimatePresence>
    </div>
  )
}
