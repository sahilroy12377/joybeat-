import { useState } from 'react';
import { Download } from 'lucide-react';
import { FileExplorerSection } from './components/FileExplorerSection';
import { ZipPracticalPreview } from './components/ZipPracticalPreview';
import { PROJECT_FILES, TRANSPARENT_PNG_ASSETS, WIRING_AUDIT } from './data/projectBundle';
import { downloadJoybeatProjectZip } from './utils/zipExporter';

export default function App() {
  const [downloading, setDownloading] = useState(false);
  const [statusMessage, setStatusMessage] = useState<string | null>(null);
  const [selectedSourcePath, setSelectedSourcePath] = useState<string | null>(null);

  const handleDownload = async () => {
    setDownloading(true);
    setStatusMessage(null);
    try {
      await downloadJoybeatProjectZip();
      setStatusMessage('Downloaded Joybeat-Android-Project.zip');
    } catch {
      setStatusMessage('Failed to assemble ZIP archive.');
    } finally {
      setDownloading(false);
    }
  };

  const handleSelectSourceFile = (path: string) => {
    setSelectedSourcePath(path);
    const el = document.getElementById('source-files');
    if (el) el.scrollIntoView({ behavior: 'smooth', block: 'start' });
  };

  const totalZipFiles = PROJECT_FILES.length + TRANSPARENT_PNG_ASSETS.length;

  const auditRows = [
    { label: 'App name / Package', value: `${WIRING_AUDIT.appName} (${WIRING_AUDIT.packageName})` },
    { label: 'Kotlin source files (incl. SignalAnalyzer)', value: `${WIRING_AUDIT.kotlinFiles}` },
    { label: 'XML layouts, anims, vectors & manifest', value: `${WIRING_AUDIT.xmlFiles}` },
    { label: 'Transparent RGBA PNG cutouts', value: `${WIRING_AUDIT.cutoutPngs}` },
    { label: 'Missing resource references', value: `${WIRING_AUDIT.missingResources}` },
    { label: 'Missing manifest components', value: `${WIRING_AUDIT.missingManifestComponents}` },
    { label: 'Missing required SQLite v3 columns', value: `${WIRING_AUDIT.missingSqliteColumns}` },
    { label: 'Raw developer jargon in UI XML', value: `${WIRING_AUDIT.rawJargonInUi}` },
    { label: 'TODO / FIXME / placeholder hits', value: `${WIRING_AUDIT.todoOrStubHits}` },
  ];

  return (
    <div className="min-h-screen bg-[#F4F6F8] text-[#0F172A]">
      <header className="sticky top-0 z-20 bg-[#F4F6F8]/95 backdrop-blur border-b border-[#E2E8F0]">
        <div className="max-w-6xl mx-auto px-6 h-16 flex items-center justify-between gap-8">
          <span className="text-lg font-bold tracking-tight text-[#0F172A] whitespace-nowrap shrink-0">
            Joybeat
          </span>

          <nav className="hidden md:flex items-center gap-6 text-sm font-medium text-[#475569]">
            <a href="#preview" className="hover:text-[#0F172A] transition-colors whitespace-nowrap shrink-0">
              Preview
            </a>
            <a href="#audit" className="hover:text-[#0F172A] transition-colors whitespace-nowrap shrink-0">
              Audit
            </a>
            <a href="#cutouts" className="hover:text-[#0F172A] transition-colors whitespace-nowrap shrink-0">
              Cutouts
            </a>
            <a href="#source-files" className="hover:text-[#0F172A] transition-colors whitespace-nowrap shrink-0">
              Source Files
            </a>
          </nav>

          <button
            type="button"
            onClick={handleDownload}
            disabled={downloading}
            className="flex items-center gap-2 px-4 py-2 text-xs font-medium text-white bg-[#0F172A] rounded-lg hover:bg-[#1E293B] disabled:opacity-60 transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            <Download className="w-3.5 h-3.5" aria-hidden="true" />
            {downloading ? 'Packaging...' : 'Download ZIP'}
          </button>
        </div>
      </header>

      <main className="max-w-6xl mx-auto px-6 py-10 space-y-12">
        <section className="flex flex-col md:flex-row md:items-end justify-between gap-6 pb-8 border-b border-[#E2E8F0]">
          <div className="max-w-2xl">
            <p className="text-xs font-medium text-[#0F766E]">
              com.joybeat.app · Kotlin + XML Views · minSdk 26 / targetSdk 35 · SQLite v3 (48h retention)
            </p>
            <h1 className="mt-2 text-3xl font-semibold tracking-tight text-[#0F172A] text-balance">
              Joybeat Android project archive
            </h1>
            <p className="mt-2 text-sm text-[#475569] leading-relaxed">
              Contains {totalZipFiles} real files ({PROJECT_FILES.length} Kotlin/XML/Gradle/Python/README files and {TRANSPARENT_PNG_ASSETS.length} alpha-channel PNG cutouts). Includes automatic session lifecycle with orphan recovery, name-first + MAC auto-bind matching, animated Unknown Device overlay, ic_device_makpower_premium.xml, proximity trend &amp; drop diagnostics, and rolling 48-hour log retention.
            </p>
            {statusMessage && (
              <p className="mt-2 text-xs font-medium text-[#0F766E]" role="status">
                {statusMessage}
              </p>
            )}
          </div>

          <button
            type="button"
            onClick={handleDownload}
            disabled={downloading}
            className="px-5 py-2.5 text-sm font-medium text-white bg-[#0F766E] rounded-lg hover:bg-[#0D655E] disabled:opacity-60 transition-colors whitespace-nowrap shrink-0 cursor-pointer"
          >
            {downloading ? 'Building archive...' : `Download ${totalZipFiles} files (.zip)`}
          </button>
        </section>

        <ZipPracticalPreview onSelectSourceFile={handleSelectSourceFile} />

        <section id="audit" className="space-y-4">
          <h2 className="text-xl font-semibold tracking-tight text-[#0F172A]">
            Final Wiring Verification
          </h2>
          <div className="rounded-xl bg-white border border-[#E2E8F0] overflow-hidden divide-y divide-[#E2E8F0]">
            {auditRows.map((row) => (
              <div
                key={row.label}
                className="px-5 py-3 flex items-center justify-between gap-4 text-sm"
              >
                <span className="text-[#334155]">{row.label}</span>
                <span className="font-mono text-xs font-medium text-[#0F172A] tabular-nums shrink-0">
                  {row.value}
                </span>
              </div>
            ))}
          </div>
        </section>

        <section id="cutouts" className="space-y-4">
          <div>
            <h2 className="text-xl font-semibold tracking-tight text-[#0F172A]">
              Bundled Transparent PNG Cutouts
            </h2>
            <p className="mt-1 text-sm text-[#475569]">
              Actual binary RGBA files packaged inside <span className="font-mono text-xs text-[#0F172A]">app/src/main/res/drawable/</span> (shown over transparency grid to verify zero white background box). Wired Makpower defaults to <span className="font-mono text-xs text-[#0F172A]">ic_device_makpower_premium.xml</span>.
            </p>
          </div>

          <div className="grid grid-cols-1 md:grid-cols-3 gap-5">
            {TRANSPARENT_PNG_ASSETS.map((asset) => (
              <div
                key={asset.zipPath}
                className="rounded-xl bg-white border border-[#E2E8F0] p-4 flex flex-col"
              >
                <div
                  className="h-44 rounded-lg flex items-center justify-center p-3"
                  style={{
                    backgroundImage:
                      'linear-gradient(45deg, #E2E8F0 25%, transparent 25%), linear-gradient(-45deg, #E2E8F0 25%, transparent 25%), linear-gradient(45deg, transparent 75%, #E2E8F0 75%), linear-gradient(-45deg, transparent 75%, #E2E8F0 75%)',
                    backgroundSize: '16px 16px',
                    backgroundPosition: '0 0, 0 8px, 8px -8px, -8px 0px',
                    backgroundColor: '#F8FAFC',
                  }}
                >
                  <img
                    src={asset.url}
                    alt={asset.deviceName}
                    referrerPolicy="no-referrer"
                    className="h-36 w-36 object-contain"
                  />
                </div>
                <p className="mt-3 text-sm font-semibold text-[#0F172A]">{asset.deviceName}</p>
                <p className="mt-0.5 text-xs font-mono text-[#0F766E]">{asset.drawableName}</p>
                <p className="mt-1 text-xs text-[#64748B]">{asset.spec}</p>
              </div>
            ))}
          </div>
        </section>

        <FileExplorerSection externalSelectedPath={selectedSourcePath} />
      </main>
    </div>
  );
}
