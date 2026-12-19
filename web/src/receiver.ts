export function createReceiverView(document: Document, onStop?: () => void) {
  const video = document.querySelector('video');
  const status = document.querySelector('[role="status"]');
  const stop = document.querySelector<HTMLButtonElement>('#stop');

  if (!video || !status || !stop) {
    throw new Error('Receiver controls are missing');
  }

  stop.addEventListener('click', () => {
    if (onStop) {
      onStop();
      return;
    }
    video.srcObject = null;
    status.textContent = 'Stopped';
    stop.disabled = true;
  });

  return {
    showStream(stream: MediaStream) {
      video.srcObject = stream;
      stop.disabled = false;
    },
    clearStream() {
      video.srcObject = null;
    },
    setCanStop(enabled: boolean) {
      stop.disabled = !enabled;
    },
    setStatus(message: string) {
      status.textContent = message;
    },
  };
}
