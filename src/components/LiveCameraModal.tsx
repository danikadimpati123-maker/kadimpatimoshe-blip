import React, { useEffect, useRef, useState } from 'react';
import { Video, Mic, Volume2, VolumeX, RefreshCw, Sun } from 'lucide-react';
import { startParentWebRTCSession, WebRTCSignalingSession } from '../services/webrtc';
import { database, sendCmd } from '../services/firebase';
import { ref, onValue } from 'firebase/database';

interface Props {
  device: any;
  parentUid: string;
  onClose: () => void;
}

export const LiveCameraModal: React.FC<Props> = ({ device, parentUid, onClose }) => {
  const videoRef = useRef<HTMLVideoElement>(null);
  const [mode, setMode] = useState<'camera' | 'audio'>('camera');
  const [facing, setFacing] = useState<'front' | 'back'>('back');
  const [isMuted, setIsMuted] = useState<boolean>(false);
  const [lowLightBoost, setLowLightBoost] = useState<boolean>(false);
  const [status, setStatus] = useState('Connecting to child stream...');
  const peerSessionRef = useRef<WebRTCSignalingSession | null>(null);
  const facingRef = useRef<'front' | 'back'>('back');
  const isStoppedByParentRef = useRef<boolean>(false);
  const streamStartedRef = useRef<boolean>(false);

  useEffect(() => {
    facingRef.current = facing;
  }, [facing]);

  useEffect(() => {
    if (mode !== 'camera') {
      setLowLightBoost(false);
    }
  }, [mode]);

  const targetCode = String(device.pairingCode || device.deviceId || '')
    .trim()
    .toUpperCase()
    .replace(/^DEV_|^CHILD_/i, '');

  const syncVideoToLiveEdge = () => {
    const el = videoRef.current;
    if (!el) return;
    try {
      if (el.buffered && el.buffered.length > 0) {
        const end = el.buffered.end(el.buffered.length - 1);
        if (end - el.currentTime > 1.2) {
          el.currentTime = Math.max(0, end - 0.25);
        }
      }
      if (el.paused) {
        el.play().catch(() => {});
      }
    } catch {
      // ignore buffer or playback sync errors on live streams
    }
  };

  useEffect(() => {
    let isMounted = true;
    let streamUnsub: (() => void) | null = null;
    isStoppedByParentRef.current = false;
    streamStartedRef.current = false;
    setStatus(mode === 'audio' ? 'Connecting to child microphone...' : 'Connecting to child camera...');

    if (database && targetCode) {
      const streamRef = ref(database, `devices/${targetCode}/stream`);
      streamUnsub = onValue(streamRef, (snap) => {
        if (!isMounted) return;
        if (!snap.exists()) {
          if (!isStoppedByParentRef.current && streamStartedRef.current) {
            setStatus('Stream stopped by child device');
          }
          return;
        }
        const data = snap.val();
        if (data?.status === 'stopped') {
          if (!isStoppedByParentRef.current && streamStartedRef.current) {
            setStatus('Stream stopped by child device');
          }
        } else if (data?.status === 'active' || data?.status === 'streaming') {
          streamStartedRef.current = true;
          setStatus((prev) =>
            prev.includes('Active') ? prev : 'Child stream ready • Connecting media...'
          );
        }
      });
    }

    startParentWebRTCSession(device.deviceId, parentUid, device.childId, {
      pairingCode: device.pairingCode,
      mode,
      cameraFacing: facingRef.current,
      onStream: (stream) => {
        if (isMounted && videoRef.current) {
          streamStartedRef.current = true;
          videoRef.current.srcObject = stream;
          videoRef.current.onloadedmetadata = syncVideoToLiveEdge;
          videoRef.current.play().catch(() => {});
          setStatus(mode === 'audio' ? 'Live Audio Active' : 'Live Camera Active');
        }
      },
      onStatusChange: (msg) => {
        if (isMounted) setStatus(msg);
      },
      onError: (err) => {
        if (isMounted) setStatus(`Stream Error: ${err.message}`);
      },
    }).then((session) => {
      if (isMounted) {
        peerSessionRef.current = session;
      } else {
        session.cleanup();
      }
    });

    return () => {
      isMounted = false;
      if (streamUnsub) {
        try {
          streamUnsub();
        } catch {
          // ignore
        }
        streamUnsub = null;
      }
      if (peerSessionRef.current) {
        peerSessionRef.current.cleanup();
        peerSessionRef.current = null;
      }
      if (videoRef.current) {
        videoRef.current.onloadedmetadata = null;
        videoRef.current.srcObject = null;
      }
    };
  }, [device.deviceId, device.pairingCode, parentUid, device.childId, mode, targetCode]);

  const handleSwitchLens = async () => {
    const nextFacing = facing === 'front' ? 'back' : 'front';
    setFacing(nextFacing);
    facingRef.current = nextFacing;
    setStatus(`Switching to ${nextFacing} camera...`);

    if (peerSessionRef.current) {
      await peerSessionRef.current.switchCamera(nextFacing);
    } else if (targetCode) {
      await sendCmd(targetCode, 'switchCamera', {
        cameraFacing: nextFacing,
        parentUid,
        childId: device.childId,
      });
    }
  };

  const handleClose = () => {
    isStoppedByParentRef.current = true;
    if (peerSessionRef.current) {
      peerSessionRef.current.cleanup();
      peerSessionRef.current = null;
    }
    onClose();
  };

  return (
    <div className="fixed inset-0 bg-black/90 flex flex-col items-center justify-center z-50 p-4">
      {/* Status Badge */}
      <div className="absolute top-6 px-4 py-1.5 bg-emerald-500/20 border border-emerald-500/50 rounded-full text-emerald-300 text-xs font-bold flex items-center gap-2">
        <span className="w-2 h-2 rounded-full bg-emerald-400 animate-pulse" />
        <span>{status}</span>
      </div>

      {/* Video / Audio Viewport */}
      <div className="relative w-full max-w-3xl aspect-video bg-neutral-900 rounded-2xl overflow-hidden shadow-2xl border border-white/10 flex items-center justify-center">
        <video
          ref={videoRef}
          autoPlay
          playsInline
          muted={isMuted}
          onTimeUpdate={syncVideoToLiveEdge}
          className={`w-full h-full object-contain transition-all duration-200 ${
            mode === 'audio' ? 'opacity-0 absolute inset-0' : ''
          } ${mode === 'camera' && lowLightBoost ? 'brightness-125 contrast-110' : ''}`}
        />
        {mode === 'audio' && (
          <div className="flex flex-col items-center gap-3 text-center px-6">
            <div className="w-20 h-20 rounded-full bg-emerald-500/15 border border-emerald-500/40 flex items-center justify-center text-emerald-400 animate-pulse">
              <Mic className="w-9 h-9" />
            </div>
            <p className="text-white font-bold text-sm">Live Audio Monitoring</p>
            <p className="text-neutral-400 text-xs">{device.deviceModelName || targetCode}</p>
          </div>
        )}
      </div>

      {/* Control Bar */}
      <div className="mt-6 flex flex-wrap items-center justify-center gap-3">
        <button
          type="button"
          onClick={() => setMode('camera')}
          className={`flex items-center gap-2 px-4 py-2.5 rounded-xl text-xs font-bold border transition-all ${
            mode === 'camera'
              ? 'bg-emerald-600 border-emerald-500 text-white'
              : 'bg-white/10 hover:bg-white/20 text-white border-white/10'
          }`}
        >
          <Video className="w-4 h-4" />
          <span>Live Camera</span>
        </button>

        <button
          type="button"
          onClick={() => setMode('audio')}
          className={`flex items-center gap-2 px-4 py-2.5 rounded-xl text-xs font-bold border transition-all ${
            mode === 'audio'
              ? 'bg-emerald-600 border-emerald-500 text-white'
              : 'bg-white/10 hover:bg-white/20 text-white border-white/10'
          }`}
        >
          <Mic className="w-4 h-4" />
          <span>Live Mic</span>
        </button>

        {mode === 'camera' && (
          <button
            type="button"
            onClick={handleSwitchLens}
            className="flex items-center gap-2 px-4 py-2.5 bg-white/10 hover:bg-white/20 text-white rounded-xl transition-all text-xs font-bold border border-white/10"
          >
            <RefreshCw className="w-4 h-4" />
            <span>Switch Lens ({facing})</span>
          </button>
        )}

        {mode === 'camera' && (
          <button
            type="button"
            onClick={() => setLowLightBoost((prev) => !prev)}
            className={`flex items-center gap-2 px-4 py-2.5 rounded-xl text-xs font-bold border transition-all ${
              lowLightBoost
                ? 'bg-amber-500/25 border-amber-400/60 text-amber-200'
                : 'bg-white/10 hover:bg-white/20 text-white border-white/10'
            }`}
          >
            <Sun className="w-4 h-4" />
            <span>{lowLightBoost ? 'Low-Light: ON' : 'Low-Light'}</span>
          </button>
        )}

        <button
          type="button"
          onClick={() => setIsMuted((m) => !m)}
          className="flex items-center gap-2 px-4 py-2.5 bg-white/10 hover:bg-white/20 text-white rounded-xl transition-all text-xs font-bold border border-white/10"
        >
          {isMuted ? <VolumeX className="w-4 h-4 text-rose-400" /> : <Volume2 className="w-4 h-4 text-emerald-400" />}
          <span>{isMuted ? 'Unmute' : 'Mute'}</span>
        </button>

        <button
          type="button"
          onClick={handleClose}
          className="px-6 py-2.5 bg-rose-600 hover:bg-rose-700 text-white rounded-xl transition-all text-xs font-bold shadow-lg shadow-rose-900/20"
        >
          Stop Stream
        </button>
      </div>
    </div>
  );
};
