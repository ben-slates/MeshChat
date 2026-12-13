import { useEffect, useState } from 'react'
import { motion } from 'framer-motion'
import {
  ArrowRight,
  Bluetooth,
  CheckCheck,
  ChevronDown,
  Cpu,
  Download,
  ExternalLink,
  Film,
  Fingerprint,
  Github,
  KeyRound,
  Lock,
  MessageSquare,
  Mic,
  Mountain,
  QrCode,
  Radio,
  Shield,
  ShieldCheck,
  Smartphone,
  Sparkles,
  WifiOff,
  Zap,
} from 'lucide-react'
import { HeroPhoneMockup, StepPhonePreview } from './components/MeshPhoneMockup'
import { QrCodeGraphic, QrDownloadModal } from './components/QrDownloadModal'

const FALLBACK_APK_URL = 'https://github.com/ben-slates/MeshChat/releases/latest/download/MeshChat.apk'
const RELEASES_URL = 'https://github.com/ben-slates/MeshChat/releases'
const REPO_URL = 'https://github.com/ben-slates/MeshChat'

function MeshLogo({ className = 'h-8 w-8' }) {
  return (
    <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 108 108" className={className}>
      <defs>
        <linearGradient id="navLogoGrad" x1="0" y1="0" x2="1" y2="1">
          <stop offset="0%" stopColor="#6366F1" />
          <stop offset="100%" stopColor="#06B6D4" />
        </linearGradient>
      </defs>
      <rect width="108" height="108" rx="26" fill="#141B24" />
      <circle cx="54" cy="54" r="42" fill="#0B0F14" stroke="rgba(255,255,255,0.1)" strokeWidth="1.5" />
      <path d="M34,39 A24,24 0 0,0 34,69" fill="none" stroke="url(#navLogoGrad)" strokeWidth="4" strokeLinecap="round" />
      <path d="M74,39 A24,24 0 0,1 74,69" fill="none" stroke="url(#navLogoGrad)" strokeWidth="4" strokeLinecap="round" />
      <path d="M42,45 A14,14 0 0,0 42,63" fill="none" stroke="#20C997" strokeWidth="4" strokeLinecap="round" />
      <path d="M66,45 A14,14 0 0,1 66,63" fill="none" stroke="#20C997" strokeWidth="4" strokeLinecap="round" />
      <circle cx="54" cy="54" r="6" fill="#06B6D4" />
    </svg>
  )
}

const STEPS = [
  {
    num: '01',
    title: 'Generate Hardware-Sealed Keys',
    desc: 'Open MeshChat and enter your display name. A unique Ed25519 signing key and X25519 key-exchange identity are generated offline in Rust and sealed in Android Keystore.',
  },
  {
    num: '02',
    title: 'Discover Nearby BLE Mesh Peers',
    desc: 'Each phone runs dual-role Bluetooth Low Energy (GATT Central + Peripheral). Nearby devices and multi-hop peers exchange signed announcements, bios, and profile DPs automatically.',
  },
  {
    num: '03',
    title: 'Chat Across Up to 7 Hops',
    desc: 'Send text, compressed photos, and voice notes. Intermediate phones relay opaque encrypted bytes while only the recipient decrypts—returning blue read ticks and storing history locally.',
  },
]

const SCENARIO_CARDS = [
  {
    badge: 'Zero Infrastructure',
    icon: WifiOff,
    title: 'Crowded Festivals & Dead Zones',
    body: 'When cellular towers saturate or drop completely, nearby Android devices form a self-healing BLE GATT relay without Wi-Fi or SIM connectivity.',
    meta: 'No INTERNET permission in AndroidManifest.xml',
  },
  {
    badge: 'Cryptographic Privacy',
    icon: Shield,
    title: 'Relay-Blind Multi-Hop Routing',
    body: 'Intermediate devices verify Ed25519 signatures, decrement TTL (max 7 hops), deduplicate via LRU cache, and forward ciphertext they mathematically cannot read.',
    meta: 'ChaCha20-Poly1305 • X25519 • HKDF-SHA256',
  },
  {
    badge: 'Field Communication',
    icon: Mountain,
    title: 'Off-Grid Trails & Expeditions',
    body: 'Send compressed JPEG trail photos (<= 32 KB) and AAC voice notes over flow-controlled 517-byte MTU BLE frames with store-and-forward queuing.',
    meta: 'Callback-synchronized GATT flow control',
  },
  {
    badge: 'WhatsApp-Familiar UX',
    icon: CheckCheck,
    title: 'Full Delivery, Read, Edit & Delete',
    body: '1 gray tick when sent, 2 gray ticks when delivered over mesh, and 2 blue ticks once unlocked and read. Tap any message for Info, Edit, or Delete for everyone.',
    meta: 'E2E encrypted Control channel',
  },
  {
    badge: 'On-Device Protection',
    icon: Fingerprint,
    title: 'Keystore & Biometric Lock',
    body: 'Private keys, chat messages, photos, and synced peer DPs are encrypted at rest with AES-256-GCM. Enabling Fingerprint Lock re-locks immediately when minimized.',
    meta: 'Zero cloud databases or trackers',
  },
  {
    badge: 'Rust Core Verified',
    icon: Cpu,
    title: 'Memory-Safe Shared Engine',
    body: 'Core routing, replay window protection, and AEAD framing run in Rust (`meshchat-core` + UniFFI) backed by integration, 5-node ring, and 250+ fuzz packet tests.',
    meta: '19/19 Rust workspace tests passing',
  },
]

const FAQS = [
  {
    q: 'Does MeshChat require Wi-Fi, mobile data, or a server?',
    a: 'No. AndroidManifest.xml requests zero INTERNET or Wi-Fi permissions. All peer discovery, key exchange, text, photos, voice notes, and profile DPs travel purely over Bluetooth Low Energy (BLE GATT).',
  },
  {
    q: 'Can intermediate relay phones read messages they forward?',
    a: 'No. Direct messages are end-to-end encrypted with ChaCha20-Poly1305 using directional X25519 + HKDF-SHA256 keys before leaving your phone. Relay nodes only verify Ed25519 packet signatures and decrement TTL.',
  },
  {
    q: 'How does the Download APK button stay up to date?',
    a: 'Every Download button links directly to the latest GitHub Release asset (/releases/latest/download/MeshChat.apk) and queries the GitHub Releases API for the live version tag and APK size.',
  },
  {
    q: 'What Android devices are supported?',
    a: 'MeshChat supports Android 8.0+ (API 26 to 35) with Bluetooth Low Energy, pre-packaging stripped native Rust libraries for both arm64-v8a phones and x86_64 devices/emulators.',
  },
]

export default function App() {
  const [releaseInfo, setReleaseInfo] = useState({
    tag: 'v1.0.1',
    apkUrl: FALLBACK_APK_URL,
    sizeLabel: '12.7 MB',
    htmlUrl: `${RELEASES_URL}/tag/v1.0.1`,
  })
  const [activeStep, setActiveStep] = useState(0)
  const [openFaq, setOpenFaq] = useState(0)
  const [qrOpen, setQrOpen] = useState(false)

  useEffect(() => {
    let active = true
    fetch('https://api.github.com/repos/ben-slates/MeshChat/releases/latest', {
      headers: { Accept: 'application/vnd.github+json' },
    })
      .then((res) => (res.ok ? res.json() : null))
      .then((data) => {
        if (!active || !data) return
        const apkAsset = Array.isArray(data.assets)
          ? data.assets.find((a) => a.name?.toLowerCase().endsWith('.apk'))
          : null
        const sizeMb = apkAsset?.size ? `${(apkAsset.size / (1024 * 1024)).toFixed(1)} MB` : '12.7 MB'
        setReleaseInfo({
          tag: data.tag_name || 'v1.0.1',
          apkUrl: apkAsset?.browser_download_url || FALLBACK_APK_URL,
          sizeLabel: sizeMb,
          htmlUrl: data.html_url || RELEASES_URL,
        })
      })
      .catch(() => {})
    return () => {
      active = false
    }
  }, [])

  return (
    <div className="min-h-screen bg-[#09090B] text-white overflow-x-hidden">
      {/* A. Sticky Glass Navigation Bar */}
      <header className="sticky top-0 z-40 border-b border-white/10 bg-[#09090B]/75 backdrop-blur-xl">
        <div className="mx-auto flex max-w-6xl items-center justify-between px-4 py-3.5 sm:px-6">
          <a href="#" className="flex items-center gap-2.5">
            <MeshLogo className="h-8 w-8 rounded-xl shadow-md" />
            <span className="font-display text-lg font-bold tracking-tight text-white">MeshChat</span>
          </a>

          <nav className="hidden items-center gap-8 text-sm font-medium text-[#A1A1AA] md:flex">
            <a href="#features" className="hover:text-white transition">Features</a>
            <a href="#video" className="hover:text-white transition">Launch Video</a>
            <a href="#how-it-works" className="hover:text-white transition">How It Works</a>
            <a href="#faq" className="hover:text-white transition">FAQ</a>
          </nav>

          <a
            href={releaseInfo.apkUrl}
            download="MeshChat.apk"
            className="inline-flex items-center gap-2 rounded-full bg-gradient-to-r from-[#6366F1] to-[#06B6D4] px-4 py-2 text-xs sm:text-sm font-semibold text-white shadow-lg shadow-indigo-500/25 hover:brightness-110 transition"
          >
            <Download className="h-3.5 w-3.5" />
            Download App
          </a>
        </div>
      </header>

      {/* B. Split Hero Section */}
      <section className="hero-glow relative border-b border-white/10">
        <div className="mx-auto grid max-w-6xl grid-cols-1 items-center gap-12 px-4 py-16 sm:px-6 lg:grid-cols-12 lg:py-24">
          {/* Left Column (60%) */}
          <motion.div
            initial={{ opacity: 0, y: 18 }}
            animate={{ opacity: 1, y: 0 }}
            transition={{ duration: 0.55 }}
            className="lg:col-span-7"
          >
            <a
              href={releaseInfo.htmlUrl}
              target="_blank"
              rel="noreferrer"
              className="glass-card inline-flex items-center gap-2 rounded-full px-3.5 py-1.5 text-xs font-medium text-cyan-200 hover:border-cyan-400/50 transition"
            >
              <Sparkles className="h-3.5 w-3.5 text-cyan-400" />
              <span>{releaseInfo.tag} is now live for Android • Direct Release APK</span>
              <ArrowRight className="h-3 w-3 opacity-75" />
            </a>

            <h1 className="font-display mt-6 text-4xl font-extrabold tracking-tight text-white sm:text-5xl lg:text-6xl leading-[1.08]">
              Message Off-Grid.{' '}
              <span className="bg-gradient-to-r from-[#6366F1] via-sky-400 to-[#06B6D4] bg-clip-text text-transparent">
                Zero Internet Needed.
              </span>
            </h1>

            <p className="mt-5 max-w-xl text-base leading-relaxed text-[#A1A1AA] sm:text-lg">
              End-to-end encrypted Bluetooth Low Energy multi-hop messaging for Android. Send chats, compressed photos, and voice notes across nearby phones with zero Wi-Fi, cellular data, or servers.
            </p>

            {/* Download Badges & Triggers */}
            <div className="mt-8 flex flex-wrap items-center gap-3.5">
              <a
                href={releaseInfo.apkUrl}
                download="MeshChat.apk"
                className="inline-flex items-center gap-3 rounded-2xl bg-gradient-to-r from-[#6366F1] to-[#06B6D4] px-6 py-3.5 text-sm font-bold text-white shadow-xl shadow-indigo-500/30 hover:brightness-110 transition"
              >
                <Download className="h-5 w-5" />
                <span className="text-left leading-tight">
                  <span className="block">Download Latest APK ({releaseInfo.tag})</span>
                  <span className="block text-[11px] font-normal text-white/80">
                    Android 8.0+ • {releaseInfo.sizeLabel} • Direct Release
                  </span>
                </span>
              </a>

              <a
                href="#video"
                className="glass-card inline-flex items-center gap-2 rounded-2xl px-5 py-3.5 text-sm font-semibold text-white hover:border-white/25 transition"
              >
                <Film className="h-4 w-4 text-cyan-300" />
                Watch Launch Video
              </a>

              <button
                type="button"
                onClick={() => setQrOpen(true)}
                className="glass-card inline-flex items-center gap-2 rounded-2xl px-4 py-3.5 text-sm font-semibold text-slate-200 hover:border-white/25 hover:text-white transition"
              >
                <QrCode className="h-4 w-4 text-indigo-300" />
                Scan QR
              </button>
            </div>

            {/* Verified Architecture Proof Micro-Bar */}
            <div className="mt-8 flex flex-wrap items-center gap-4 text-xs text-[#A1A1AA]">
              <div className="flex -space-x-2">
                {[
                  { label: 'BLE', bg: 'bg-indigo-500' },
                  { label: 'RS', bg: 'bg-cyan-500' },
                  { label: 'E2E', bg: 'bg-emerald-500' },
                ].map((badge) => (
                  <span
                    key={badge.label}
                    className={`flex h-7 w-7 items-center justify-center rounded-full border-2 border-[#09090B] ${badge.bg} text-[9px] font-bold text-white`}
                  >
                    {badge.label}
                  </span>
                ))}
              </div>
              <p>
                <span className="font-semibold text-white">19/19 Rust tests passing</span> • ChaCha20-Poly1305 • Up to{' '}
                <span className="text-cyan-300 font-medium">7 Bluetooth hops</span>
              </p>
            </div>
          </motion.div>

          {/* Right Column (40%) */}
          <motion.div
            initial={{ opacity: 0, scale: 0.96 }}
            animate={{ opacity: 1, scale: 1 }}
            transition={{ duration: 0.65, delay: 0.1 }}
            className="lg:col-span-5"
          >
            <HeroPhoneMockup />
          </motion.div>
        </div>
      </section>

      {/* Launch Video Showcase (/brag + Hyperframes) */}
      <section id="video" className="border-b border-white/10 py-16 sm:py-20">
        <div className="mx-auto max-w-5xl px-4 sm:px-6">
          <div className="mb-8 flex flex-col items-start justify-between gap-4 sm:flex-row sm:items-end">
            <div>
              <p className="text-xs font-semibold uppercase tracking-widest text-cyan-400">Product Film</p>
              <h2 className="font-display mt-2 text-2xl font-bold text-white sm:text-3xl">
                See MeshChat in 20 Seconds
              </h2>
            </div>
            <p className="text-xs text-[#A1A1AA]">
              Rendered locally with <span className="text-white font-medium">Hyperframes</span> using the MeshChat dark UI.
            </p>
          </div>

          <div className="glass-card overflow-hidden rounded-3xl p-2 shadow-[0_25px_80px_-20px_rgba(99,102,241,0.35)]">
            <video
              src={`${import.meta.env.BASE_URL}meshchat-launch.mp4`}
              poster={`${import.meta.env.BASE_URL}meshchat-poster.jpg`}
              controls
              playsInline
              preload="auto"
              className="aspect-video w-full rounded-2xl bg-[#09090B] object-cover"
            >
              Your browser cannot play the video.{' '}
              <a href={`${import.meta.env.BASE_URL}meshchat-launch.mp4`} className="text-cyan-300 underline">
                Open or download the MP4
              </a>.
            </video>
          </div>
        </div>
      </section>

      {/* C. Bento Grid Features Section */}
      <section id="features" className="border-b border-white/10 py-20 sm:py-24">
        <div className="mx-auto max-w-6xl px-4 sm:px-6">
          <div className="mb-12 max-w-2xl">
            <p className="text-xs font-semibold uppercase tracking-widest text-indigo-400">Core Capabilities</p>
            <h2 className="font-display mt-2 text-3xl font-bold text-white sm:text-4xl">
              Built like a modern messenger. Engineered like a tactical radio mesh.
            </h2>
          </div>

          <div className="grid grid-cols-1 gap-6 md:grid-cols-3">
            {/* Card 1 (Wide - 2 cols) */}
            <div className="glass-card glass-card-hover rounded-3xl p-7 md:col-span-2">
              <div className="flex items-center justify-between">
                <span className="inline-flex items-center gap-2 rounded-full bg-indigo-500/15 px-3 py-1 text-xs font-semibold text-indigo-300">
                  <Radio className="h-3.5 w-3.5" /> Multi-Hop BLE Mesh (TTL = 7)
                </span>
                <span className="text-xs text-[#A1A1AA]">Store & Forward</span>
              </div>
              <h3 className="font-display mt-4 text-xl font-bold text-white">
                Reach devices beyond direct Bluetooth range
              </h3>
              <p className="mt-2 max-w-xl text-sm text-[#A1A1AA]">
                Every Android phone acts as both BLE GATT Central and Peripheral. Packets hop automatically across up to 7 intermediate phones with bounded LRU deduplication to eliminate forwarding loops.
              </p>

              {/* Live 3-Node Relay Micro-Diagram */}
              <div className="mt-6 grid grid-cols-1 gap-3 sm:grid-cols-3">
                {[
                  { name: 'Phone A (Sender)', role: 'Encrypts with X25519 + ChaCha20', accent: 'border-indigo-500/40 text-indigo-300' },
                  { name: 'Phone B (Relay)', role: 'Verifies Ed25519 • Cannot Decrypt', accent: 'border-amber-500/40 text-amber-300' },
                  { name: 'Phone C (Recipient)', role: 'Decrypts & Sends Blue Read Tick', accent: 'border-cyan-500/40 text-cyan-300' },
                ].map((node) => (
                  <div key={node.name} className={`rounded-2xl border bg-white/[0.03] p-3.5 ${node.accent}`}>
                    <p className="text-xs font-bold text-white">{node.name}</p>
                    <p className="mt-1 text-[11px] opacity-85">{node.role}</p>
                  </div>
                ))}
              </div>
            </div>

            {/* Card 2 (1 col) */}
            <div className="glass-card glass-card-hover rounded-3xl p-7 flex flex-col justify-between">
              <div>
                <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-cyan-500/15 text-cyan-300">
                  <KeyRound className="h-5 w-5" />
                </div>
                <p className="font-display mt-5 text-2xl font-extrabold text-white">Zero Internet</p>
                <p className="mt-2 text-sm text-[#A1A1AA]">
                  No cloud servers, no SIM card, and zero <code className="text-cyan-300">INTERNET</code> permission in the manifest. All cryptographic material stays inside hardware-backed Android Keystore.
                </p>
              </div>
              <div className="mt-6 flex items-center gap-2 text-xs font-semibold text-emerald-400">
                <ShieldCheck className="h-4 w-4" />
                AES-256-GCM + Biometric App Lock
              </div>
            </div>

            {/* Card 3 (1 col) */}
            <div className="glass-card glass-card-hover rounded-3xl p-7 flex flex-col justify-between">
              <div>
                <div className="flex h-11 w-11 items-center justify-center rounded-2xl bg-indigo-500/15 text-indigo-300">
                  <Mic className="h-5 w-5" />
                </div>
                <h3 className="font-display mt-5 text-xl font-bold text-white">
                  Voice Notes, Photos & Read Receipts
                </h3>
                <p className="mt-2 text-sm text-[#A1A1AA]">
                  Live mic amplitude recorder bar, segmented playback waveforms, compressed JPEG photos with full-screen lightbox, and E2E encrypted Edit & Delete for everyone.
                </p>
              </div>
              <div className="mt-6 flex items-center gap-3 text-xs text-slate-300">
                <span className="flex items-center gap-1"><CheckCheck className="h-4 w-4 text-[#53BDEB]" /> 3-State Ticks</span>
                <span>•</span>
                <span>Flow-Controlled BLE</span>
              </div>
            </div>

            {/* Card 4 (Wide - 2 cols) */}
            <div className="glass-card glass-card-hover rounded-3xl p-7 md:col-span-2">
              <div className="flex flex-col justify-between gap-6 sm:flex-row sm:items-center">
                <div className="max-w-md">
                  <span className="inline-flex items-center gap-2 rounded-full bg-cyan-500/15 px-3 py-1 text-xs font-semibold text-cyan-300">
                    <Smartphone className="h-3.5 w-3.5" /> Profiles, Persistence & Foreground Relay
                  </span>
                  <h3 className="font-display mt-4 text-xl font-bold text-white">
                    Encrypted Contact Profiles & Persistent History
                  </h3>
                  <p className="mt-2 text-sm text-[#A1A1AA]">
                    Peers automatically sync their display name, bio, and compressed profile DP over encrypted channels. Chats, media, unread badges, and peer profiles persist encrypted at rest across reboots, kept alive in background via an Android <code className="text-indigo-300">connectedDevice</code> Foreground Service.
                  </p>
                </div>
                <div className="grid grid-cols-2 gap-3 shrink-0">
                  {[
                    { k: 'Keystore', v: 'AES-256-GCM' },
                    { k: 'Max Payload', v: '512 KiB / pkt' },
                    { k: 'BLE MTU', v: '517 Bytes' },
                    { k: 'ABIs', v: 'arm64 + x86_64' },
                  ].map((item) => (
                    <div key={item.k} className="rounded-2xl border border-white/10 bg-white/[0.03] px-4 py-3">
                      <p className="text-[11px] text-[#A1A1AA]">{item.k}</p>
                      <p className="font-display text-sm font-bold text-white">{item.v}</p>
                    </div>
                  ))}
                </div>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* D. Interactive 3-Step "How It Works" */}
      <section id="how-it-works" className="border-b border-white/10 py-20 sm:py-24">
        <div className="mx-auto max-w-6xl px-4 sm:px-6">
          <div className="mb-12 text-center">
            <p className="text-xs font-semibold uppercase tracking-widest text-cyan-400">How It Works</p>
            <h2 className="font-display mt-2 text-3xl font-bold text-white sm:text-4xl">
              From install to encrypted mesh in seconds
            </h2>
          </div>

          <div className="grid grid-cols-1 items-center gap-10 lg:grid-cols-12">
            <div className="space-y-4 lg:col-span-7">
              {STEPS.map((step, idx) => {
                const active = activeStep === idx
                return (
                  <button
                    key={step.num}
                    type="button"
                    onClick={() => setActiveStep(idx)}
                    onMouseEnter={() => setActiveStep(idx)}
                    className={`w-full rounded-3xl border p-6 text-left transition ${
                      active
                        ? 'border-indigo-400/60 bg-gradient-to-r from-indigo-500/15 to-cyan-500/10 shadow-lg shadow-indigo-500/10'
                        : 'border-white/10 bg-white/[0.03] hover:border-white/20'
                    }`}
                  >
                    <div className="flex items-start gap-4">
                      <span
                        className={`font-display flex h-10 w-10 shrink-0 items-center justify-center rounded-2xl text-sm font-bold ${
                          active
                            ? 'bg-gradient-to-r from-[#6366F1] to-[#06B6D4] text-white'
                            : 'bg-white/10 text-slate-300'
                        }`}
                      >
                        {step.num}
                      </span>
                      <div>
                        <h3 className="font-display text-lg font-bold text-white">{step.title}</h3>
                        <p className="mt-1.5 text-sm leading-relaxed text-[#A1A1AA]">{step.desc}</p>
                      </div>
                    </div>
                  </button>
                )
              })}
            </div>

            <div className="lg:col-span-5">
              <StepPhonePreview activeStep={activeStep} />
            </div>
          </div>
        </div>
      </section>

      {/* E. Scenarios & Verified Architecture Grid */}
      <section id="highlights" className="border-b border-white/10 py-20 sm:py-24">
        <div className="mx-auto max-w-6xl px-4 sm:px-6">
          <div className="mb-12 max-w-2xl">
            <p className="text-xs font-semibold uppercase tracking-widest text-indigo-400">Built for Reality</p>
            <h2 className="font-display mt-2 text-3xl font-bold text-white sm:text-4xl">
              Verified architecture & offline scenarios
            </h2>
          </div>

          <div className="grid grid-cols-1 gap-6 md:grid-cols-3">
            {SCENARIO_CARDS.map((card) => {
              const Icon = card.icon
              return (
                <div key={card.title} className="glass-card glass-card-hover flex flex-col justify-between rounded-3xl p-6">
                  <div>
                    <div className="flex items-center justify-between">
                      <span className="rounded-full bg-white/10 px-2.5 py-1 text-[11px] font-medium text-cyan-300">
                        {card.badge}
                      </span>
                      <Icon className="h-4 w-4 text-indigo-300" />
                    </div>
                    <h3 className="font-display mt-4 text-lg font-bold text-white">{card.title}</h3>
                    <p className="mt-2 text-sm leading-relaxed text-[#A1A1AA]">{card.body}</p>
                  </div>
                  <p className="mt-5 border-t border-white/10 pt-3 text-xs font-medium text-slate-300">
                    {card.meta}
                  </p>
                </div>
              )
            })}
          </div>
        </div>
      </section>

      {/* FAQ Section */}
      <section id="faq" className="border-b border-white/10 py-20">
        <div className="mx-auto max-w-3xl px-4 sm:px-6">
          <h2 className="font-display mb-8 text-center text-3xl font-bold text-white">
            Frequently Asked Questions
          </h2>
          <div className="space-y-3">
            {FAQS.map((item, idx) => {
              const isOpen = openFaq === idx
              return (
                <div key={item.q} className="glass-card rounded-2xl overflow-hidden">
                  <button
                    type="button"
                    onClick={() => setOpenFaq(isOpen ? -1 : idx)}
                    className="flex w-full items-center justify-between px-6 py-4 text-left"
                  >
                    <span className="font-display text-sm sm:text-base font-semibold text-white">{item.q}</span>
                    <ChevronDown
                      className={`h-4 w-4 shrink-0 text-[#A1A1AA] transition-transform ${
                        isOpen ? 'rotate-180 text-cyan-400' : ''
                      }`}
                    />
                  </button>
                  {isOpen && (
                    <div className="border-t border-white/10 px-6 py-4 text-sm leading-relaxed text-[#A1A1AA]">
                      {item.a}
                    </div>
                  )}
                </div>
              )
            })}
          </div>
        </div>
      </section>

      {/* F. Final Conversion Banner */}
      <section className="py-20">
        <div className="mx-auto max-w-5xl px-4 sm:px-6">
          <div className="relative overflow-hidden rounded-3xl border border-indigo-400/30 bg-gradient-to-br from-[#6366F1]/25 via-[#141B24] to-[#06B6D4]/20 p-8 sm:p-12 shadow-2xl">
            <div className="grid grid-cols-1 items-center gap-8 md:grid-cols-12">
              <div className="md:col-span-8">
                <span className="inline-flex items-center gap-1.5 rounded-full bg-white/10 px-3 py-1 text-xs font-semibold text-cyan-300">
                  <Zap className="h-3.5 w-3.5" /> Open Source • Zero Accounts • {releaseInfo.tag}
                </span>
                <h2 className="font-display mt-4 text-3xl font-extrabold text-white sm:text-4xl">
                  Ready to message off-grid?
                </h2>
                <p className="mt-3 max-w-xl text-sm sm:text-base text-slate-300">
                  Download the latest signed Android release APK directly from GitHub Releases, or scan the QR code on desktop to send it straight to your phone.
                </p>
                <div className="mt-7 flex flex-wrap items-center gap-3.5">
                  <a
                    href={releaseInfo.apkUrl}
                    download="MeshChat.apk"
                    className="inline-flex items-center gap-2.5 rounded-full bg-gradient-to-r from-[#6366F1] to-[#06B6D4] px-6 py-3 text-sm font-bold text-white shadow-xl shadow-indigo-500/30 hover:brightness-110 transition"
                  >
                    <Download className="h-4 w-4" />
                    Download MeshChat.apk ({releaseInfo.sizeLabel})
                  </a>
                  <a
                    href={releaseInfo.htmlUrl}
                    target="_blank"
                    rel="noreferrer"
                    className="glass-card inline-flex items-center gap-2 rounded-full px-5 py-3 text-sm font-semibold text-white hover:border-white/30 transition"
                  >
                    <Github className="h-4 w-4" />
                    View Release Notes
                    <ExternalLink className="h-3.5 w-3.5 opacity-75" />
                  </a>
                </div>
              </div>

              <div className="flex flex-col items-center md:col-span-4">
                <QrCodeGraphic value={releaseInfo.apkUrl} size={156} />
                <p className="mt-2.5 text-xs text-slate-300">Scan to download {releaseInfo.tag} APK</p>
              </div>
            </div>
          </div>
        </div>
      </section>

      {/* Minimal 4-Column Footer */}
      <footer className="border-t border-white/10 bg-[#09090B] py-12 text-sm text-[#A1A1AA]">
        <div className="mx-auto grid max-w-6xl grid-cols-2 gap-8 px-4 sm:px-6 md:grid-cols-4">
          <div className="col-span-2 md:col-span-1">
            <div className="flex items-center gap-2.5">
              <MeshLogo className="h-7 w-7 rounded-lg" />
              <span className="font-display text-base font-bold text-white">MeshChat</span>
            </div>
            <p className="mt-3 text-xs leading-relaxed">
              Offline encrypted Bluetooth multi-hop messaging for Android, powered by Rust.
            </p>
          </div>

          <div>
            <p className="font-display font-semibold text-white">Product</p>
            <ul className="mt-3 space-y-2 text-xs">
              <li><a href="#features" className="hover:text-white transition">Features</a></li>
              <li><a href="#how-it-works" className="hover:text-white transition">How It Works</a></li>
              <li><a href="#video" className="hover:text-white transition">Launch Video</a></li>
              <li><a href={releaseInfo.apkUrl} download="MeshChat.apk" className="hover:text-white transition">Download APK</a></li>
            </ul>
          </div>

          <div>
            <p className="font-display font-semibold text-white">Security & Privacy</p>
            <ul className="mt-3 space-y-2 text-xs">
              <li><a href={`${REPO_URL}/blob/main/docs/SECURITY.md`} target="_blank" rel="noreferrer" className="hover:text-white transition">Threat Model</a></li>
              <li><a href={`${REPO_URL}/blob/main/protocol/packet-format.md`} target="_blank" rel="noreferrer" className="hover:text-white transition">Packet Format v2</a></li>
              <li><a href={`${REPO_URL}/blob/main/DOCUMENTATION.md`} target="_blank" rel="noreferrer" className="hover:text-white transition">Architecture Docs</a></li>
            </ul>
          </div>

          <div>
            <p className="font-display font-semibold text-white">Source & Releases</p>
            <ul className="mt-3 space-y-2 text-xs">
              <li><a href={REPO_URL} target="_blank" rel="noreferrer" className="hover:text-white transition">GitHub Repository</a></li>
              <li><a href={RELEASES_URL} target="_blank" rel="noreferrer" className="hover:text-white transition">All Releases</a></li>
              <li><a href={releaseInfo.htmlUrl} target="_blank" rel="noreferrer" className="hover:text-white transition">Latest ({releaseInfo.tag})</a></li>
            </ul>
          </div>
        </div>
        <div className="mx-auto mt-10 max-w-6xl border-t border-white/10 px-4 pt-6 text-center text-xs text-slate-500 sm:px-6">
          MeshChat • Dual-licensed MIT / Apache-2.0 • Android Only (API 26+)
        </div>
      </footer>

      <QrDownloadModal
        open={qrOpen}
        onClose={() => setQrOpen(false)}
        downloadUrl={releaseInfo.apkUrl}
        versionTag={releaseInfo.tag}
      />
    </div>
  )
}
