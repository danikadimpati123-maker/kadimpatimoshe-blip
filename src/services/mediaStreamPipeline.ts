export interface MediaPipelineOptions {
  mode: 'camera' | 'audio' | 'screen';
  cameraFacing?: 'front' | 'back' | 'user' | 'environment' | string;
  isCleanedUp: () => boolean;
  onStatusChange?: (status: string) => void;
  onError?: (err: Error) => void;
  onStream?: (stream: MediaStream) => void;
  onLocalStream?: (stream: MediaStream) => void;
}

export const acquireAndConfigureMediaStream = async (
  peer: RTCPeerConnection,
  options: MediaPipelineOptions
): Promise<{ stream: MediaStream | null }> => {
  const mode = options.mode;
  let localStream: MediaStream | null = null;

  if (mode === 'screen') {
    options.onStatusChange?.('Requesting screen sharing access…');
    try {
      if (!(navigator.mediaDevices as any)?.getDisplayMedia) {
        throw new Error('Screen sharing is not supported in this browser.');
      }
      try {
        localStream = await (navigator.mediaDevices as any).getDisplayMedia({
          video: {
            cursor: 'always',
            displaySurface: 'monitor',
          } as any,
          audio: true,
        });
      } catch {
        localStream = await (navigator.mediaDevices as any).getDisplayMedia({
          video: {
            cursor: 'always',
            displaySurface: 'monitor',
          } as any,
          audio: false,
        });
      }
    } catch (screenErr: any) {
      const msg =
        screenErr?.message?.includes('Permission') || screenErr?.name === 'NotAllowedError'
          ? 'Permission denied'
          : (screenErr?.message || 'Screen sharing is not supported in this browser.');
      const err = new Error(msg);
      options.onError?.(err);
      throw err;
    }
  } else {
    options.onStatusChange?.(
      mode === 'audio' ? 'Requesting microphone access…' : 'Requesting camera & mic access…'
    );
    const facingIdeal =
      options.cameraFacing === 'front' || options.cameraFacing === 'user'
        ? 'user'
        : 'environment';
    try {
      localStream = await navigator.mediaDevices.getUserMedia({
        video:
          mode === 'camera'
            ? {
                facingMode: { ideal: facingIdeal },
                width: { ideal: 640 },
                height: { ideal: 480 },
                frameRate: { ideal: 20, max: 30 },
              }
            : false,
        audio: true,
      });
    } catch (mediaErr: any) {
      const msg =
        mediaErr?.message?.includes('Permission') || mediaErr?.name === 'NotAllowedError'
          ? 'Permission denied'
          : (mediaErr?.message || 'Camera or microphone permission denied.');
      const err = new Error(msg);
      options.onError?.(err);
      throw err;
    }
  }

  if (options.isCleanedUp() || !localStream) {
    localStream?.getTracks().forEach((t) => t.stop());
    return { stream: null };
  }

  const streamToUse: MediaStream = localStream;

  options.onLocalStream?.(streamToUse);
  if (!options.onLocalStream) {
    options.onStream?.(streamToUse);
  }

  for (const track of streamToUse.getTracks()) {
    if (track.kind === 'video' && mode === 'camera' && track.applyConstraints) {
      try {
        await track.applyConstraints({
          advanced: [{ focusMode: 'continuous' } as any],
        });
      } catch {
        // ignore if device/browser does not expose focusMode constraint
      }
    }

    const sender = peer.addTrack(track, streamToUse);
    if (track.kind === 'video' && mode === 'camera' && sender.getParameters) {
      try {
        const params = sender.getParameters();
        if (!params.encodings || params.encodings.length === 0) {
          params.encodings = [{}];
        }
        params.encodings[0].maxBitrate = 250_000;
        (params as any).degradationPreference = 'balanced';
        await sender.setParameters(params);
      } catch {
        // ignore unsupported browser encoder params
      }
    }
  }

  return { stream: streamToUse };
};
