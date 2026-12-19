import JSZip from 'jszip';
import { PROJECT_FILES, TRANSPARENT_PNG_ASSETS } from '../data/projectBundle';

export async function downloadJoybeatProjectZip(): Promise<void> {
  const zip = new JSZip();
  const rootFolder = zip.folder('Joybeat-Android');
  if (!rootFolder) {
    throw new Error('Could not initialize ZIP archive.');
  }

  for (const file of PROJECT_FILES) {
    rootFolder.file(file.path, file.content);
  }

  await Promise.all(
    TRANSPARENT_PNG_ASSETS.map(async (asset) => {
      const response = await fetch(asset.url);
      if (!response.ok) {
        throw new Error(`Missing drawable asset: ${asset.zipPath}`);
      }
      const blob = await response.blob();
      rootFolder.file(asset.zipPath, blob);
    }),
  );

  const zipBlob = await zip.generateAsync({ type: 'blob' });
  const url = URL.createObjectURL(zipBlob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = 'Joybeat-Android-Project.zip';
  document.body.appendChild(anchor);
  anchor.click();
  document.body.removeChild(anchor);
  setTimeout(() => URL.revokeObjectURL(url), 1000);
}
