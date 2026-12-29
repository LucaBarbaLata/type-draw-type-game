import React from "react";
import styled, { keyframes } from "styled-components";

import Scrollable from "./Scrollable";
import RoundTimer from "./RoundTimer";
import ThemedIcon from "./ThemedIcon";
import { blobToDataURL, isImageDataUrl, makePlaceholderImage, prepareUploadImage, UploadImageError } from "./imageUtils";

import "./Upload.css";

/** If the server has not moved us on after this long, assume the upload was rejected and let the player retry. */
const SEND_TIMEOUT_MS = 8000;

const FILE_INPUT_ID = "upload-photo-input";

type Status = "idle" | "preparing" | "ready" | "sending" | "error";

const Upload = ({
  round,
  rounds,
  roundTimerSeconds,
  handleDone,
  onSubmit,
  onUrgentStart,
  onTick,
  onTimerExpire,
  cacheKey,
}: {
  round: number;
  rounds: number;
  roundTimerSeconds: number;
  handleDone: (image: Blob) => void;
  onSubmit?: () => void;
  onUrgentStart?: () => void;
  onTick?: () => void;
  onTimerExpire?: () => void;
  cacheKey?: string;
}) => {
  const [status, setStatus] = React.useState<Status>("idle");
  const [errorMessage, setErrorMessage] = React.useState<string | null>(null);
  const [previewUrl, setPreviewUrl] = React.useState<string | null>(null);
  const blobRef = React.useRef<Blob | null>(null);
  const sendTimeoutRef = React.useRef<number | undefined>(undefined);

  // The preview is always an object URL of a blob we hold, never a string taken from storage (issue #55)
  const previewUrlRef = React.useRef<string | null>(null);
  const replacePreview = React.useCallback((blob: Blob | null) => {
    blobRef.current = blob;
    if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current);
    previewUrlRef.current = blob ? URL.createObjectURL(blob) : null;
    setPreviewUrl(previewUrlRef.current);
  }, []);

  // Release the last preview's object URL on unmount
  React.useEffect(() => () => {
    if (previewUrlRef.current) URL.revokeObjectURL(previewUrlRef.current);
  }, []);

  // Restore a photo chosen before a page refresh
  React.useEffect(() => {
    if (!cacheKey) return;
    const cached = sessionStorage.getItem(cacheKey);
    if (!cached) return;
    if (!isImageDataUrl(cached)) {
      sessionStorage.removeItem(cacheKey);
      return;
    }
    let cancelled = false;
    window
      .fetch(cached)
      .then((res) => res.blob())
      .then((blob) => {
        if (cancelled) return;
        if (!blob.type.startsWith("image/")) throw new Error("not an image");
        replacePreview(blob);
        setStatus("ready");
      })
      .catch(() => sessionStorage.removeItem(cacheKey));
    return () => { cancelled = true; };
  }, [cacheKey, replacePreview]);

  React.useEffect(() => () => window.clearTimeout(sendTimeoutRef.current), []);

  const handleFileChosen = async (event: React.ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    event.target.value = ""; // allow picking the same file again
    if (!file) return;
    setStatus("preparing");
    setErrorMessage(null);
    try {
      const blob = await prepareUploadImage(file);
      replacePreview(blob);
      setStatus("ready");
      if (cacheKey) {
        try {
          sessionStorage.setItem(cacheKey, await blobToDataURL(blob));
        } catch { /* quota exceeded */ }
      }
    } catch (e) {
      replacePreview(null);
      setErrorMessage(e instanceof UploadImageError ? e.message : "Could not read that image. Please try another one.");
      setStatus("error");
    }
  };

  const send = React.useCallback((blob: Blob) => {
    setStatus("sending");
    setErrorMessage(null);
    if (cacheKey) sessionStorage.removeItem(cacheKey);
    onSubmit?.();
    handleDone(blob);
    // The server answers with the next player state (which unmounts this screen). If that never happens the
    // upload was rejected — let the player try again.
    window.clearTimeout(sendTimeoutRef.current);
    sendTimeoutRef.current = window.setTimeout(() => {
      setErrorMessage("Upload failed. Please try a smaller photo.");
      setStatus("error");
    }, SEND_TIMEOUT_MS);
  }, [cacheKey, handleDone, onSubmit]);

  const handleClickDone = () => {
    if (blobRef.current) send(blobRef.current);
  };

  const handleTimerExpire = React.useCallback(() => {
    onTimerExpire?.();
    if (blobRef.current) {
      send(blobRef.current);
    } else {
      makePlaceholderImage().then(send);
    }
  }, [send, onTimerExpire]);

  const busy = status === "preparing" || status === "sending";

  return (
    <Scrollable>
      {roundTimerSeconds > 0 && (
        <RoundTimer seconds={roundTimerSeconds} onExpire={handleTimerExpire} onUrgentStart={onUrgentStart} onTick={onTick} />
      )}
      <div className="Upload">
        <div>
          <div className="small">
            Round {round} of {rounds}
          </div>
          <h1>
            <CameraIcon aria-hidden="true"><ThemedIcon name="camera" label={null} /></CameraIcon> Upload
          </h1>
          <div>... a photo. Another player will have to redraw it by hand!</div>
        </div>

        {/* Opened through <label htmlFor>, not input.click(): mobile browsers (iOS Safari, in-app browsers) ignore
            a programmatic click on a hidden file input, so on phones the picker never opened */}
        <input
          id={FILE_INPUT_ID}
          type="file"
          accept="image/*"
          disabled={busy}
          onChange={handleFileChosen}
          className="Upload-input"
        />

        {previewUrl ? (
          <div className="Upload-preview">
            <img src={previewUrl} className="Drawing" alt="Your photo" />
          </div>
        ) : (
          <label htmlFor={FILE_INPUT_ID} className="button" aria-disabled={busy} data-keep-activation>
            Choose photo
          </label>
        )}

        {status === "preparing" && <StatusText>Preparing photo…</StatusText>}
        {status === "sending" && <StatusText>Sending…</StatusText>}
        {errorMessage && <ErrorText>{errorMessage}</ErrorText>}

        <div className="Upload-buttons">
          {previewUrl && (
            <label htmlFor={FILE_INPUT_ID} className="button button-red" aria-disabled={busy} data-keep-activation>
              Pick another
            </label>
          )}
          <button
            className="button"
            disabled={busy || !blobRef.current}
            onClick={handleClickDone}
          >
            Done
          </button>
        </div>
      </div>
    </Scrollable>
  );
};

export default Upload;

const pulse = keyframes`
  0%, 100% { opacity: 0.55; }
  50%       { opacity: 1; }
`;

const CameraIcon = styled.span`
  filter: var(--cyber-icon-glow);
`;

const StatusText = styled.div`
  color: var(--cyber-cyan);
  text-shadow: var(--cyber-glow);
  letter-spacing: 0.1em;
  animation: ${pulse} 1.6s ease-in-out infinite;
`;

const ErrorText = styled.div`
  color: var(--cyber-magenta);
  text-shadow: var(--cyber-glow-magenta);
  max-width: 80vw;
  text-align: center;
`;
