import { useEffect, useState } from 'react'
import QRCode from 'qrcode'
import { Download, X } from 'lucide-react'

export function QrCodeGraphic({ value, size = 160 }) {
  const [dataUrl, setDataUrl] = useState('')

  useEffect(() => {
    let active = true
    QRCode.toDataURL(value, {
      width: size * 2,
      margin: 1,
      color: {
        dark: '#09090B',
        light: '#FFFFFF',
      },
    })
      .then((url) => {
        if (active) setDataUrl(url)
      })
      .catch(() => {})
    return () => {
      active = false
    }
  }, [value, size])

  if (!dataUrl) {
    return (
      <div
        style={{ width: size, height: size }}
        className="rounded-2xl bg-white/10 animate-pulse"
      />
    )
  }

  return (
    <div className="inline-block rounded-2xl bg-white p-2.5 shadow-lg">
      <img
        src={dataUrl}
        alt="Scan QR to download MeshChat APK"
        width={size}
        height={size}
        className="block rounded-lg"
      />
    </div>
  )
}

export function QrDownloadModal({ open, onClose, downloadUrl, versionTag }) {
  if (!open) return null

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4 backdrop-blur-md"
      onClick={onClose}
    >
      <div
        className="glass-card relative w-full max-w-sm rounded-3xl p-6 text-center shadow-2xl"
        onClick={(e) => e.stopPropagation()}
      >
        <button
          type="button"
          onClick={onClose}
          aria-label="Close QR dialog"
          className="absolute right-4 top-4 rounded-full bg-white/10 p-1.5 text-slate-300 hover:bg-white/20 hover:text-white transition"
        >
          <X className="h-4 w-4" />
        </button>
        <h3 className="font-display text-lg font-bold text-white">Scan on Android</h3>
        <p className="mt-1 text-xs text-slate-400">
          Point your phone camera to directly download MeshChat ({versionTag}).
        </p>
        <div className="my-5 flex justify-center">
          <QrCodeGraphic value={downloadUrl} size={184} />
        </div>
        <a
          href={downloadUrl}
          download="MeshChat.apk"
          className="inline-flex w-full items-center justify-center gap-2 rounded-full bg-gradient-to-r from-[#6366F1] to-[#06B6D4] px-5 py-2.5 text-sm font-semibold text-white shadow-lg shadow-indigo-500/25 hover:brightness-110 transition"
        >
          <Download className="h-4 w-4" />
          Download MeshChat.apk
        </a>
      </div>
    </div>
  )
}
