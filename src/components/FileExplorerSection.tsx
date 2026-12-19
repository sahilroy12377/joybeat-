import { useEffect, useMemo, useState } from 'react';
import { Check, Copy, Search } from 'lucide-react';
import { PROJECT_FILES, type ProjectFileEntry } from '../data/projectBundle';

const STEP_TABS = [
  '1. Project & Manifest Setup',
  '2. MainActivity & Top Navigation',
  '3. True System-Wide Overlay',
  '4. Real Detection, Signal & SQLite',
  '5. Cutout Script & README',
];

interface FileExplorerSectionProps {
  externalSelectedPath?: string | null;
}

export function FileExplorerSection({ externalSelectedPath }: FileExplorerSectionProps) {
  const [selectedStep, setSelectedStep] = useState(STEP_TABS[0]);
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedPath, setSelectedPath] = useState(PROJECT_FILES[0].path);
  const [copied, setCopied] = useState(false);

  useEffect(() => {
    if (!externalSelectedPath) return;
    const match = PROJECT_FILES.find((f) => f.path === externalSelectedPath);
    if (match) {
      setSearchQuery('');
      setSelectedStep(match.section);
      setSelectedPath(match.path);
    }
  }, [externalSelectedPath]);

  const visibleFiles = useMemo(() => {
    const q = searchQuery.trim().toLowerCase();
    return PROJECT_FILES.filter((file) => {
      const matchesStep = q.length > 0 ? true : file.section === selectedStep;
      const matchesSearch =
        q.length === 0 ||
        file.path.toLowerCase().includes(q) ||
        file.name.toLowerCase().includes(q) ||
        file.content.toLowerCase().includes(q);
      return matchesStep && matchesSearch;
    });
  }, [selectedStep, searchQuery]);

  const activeFile: ProjectFileEntry =
    PROJECT_FILES.find((f) => f.path === selectedPath) ?? visibleFiles[0] ?? PROJECT_FILES[0];

  const handleCopy = async () => {
    try {
      await navigator.clipboard.writeText(activeFile.content);
      setCopied(true);
      setTimeout(() => setCopied(false), 1600);
    } catch {
      // Clipboard may be unavailable inside restricted iframes
    }
  };

  return (
    <section id="source-files" className="space-y-4">
      <div className="flex flex-col md:flex-row md:items-end justify-between gap-4">
        <div>
          <h2 className="text-xl font-semibold tracking-tight text-[#0F172A]">
            Joybeat Source Files
          </h2>
          <p className="mt-1 text-sm text-[#475569]">
            Exact files packaged into <span className="font-mono text-xs text-[#0F172A]">Joybeat-Android-Project.zip</span> in build order.
          </p>
        </div>

        <div className="relative w-full md:w-72">
          <Search
            className="w-4 h-4 text-[#64748B] absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none"
            aria-hidden="true"
          />
          <input
            type="search"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Search files or symbols"
            aria-label="Search Joybeat source files"
            className="w-full pl-9 pr-3 py-2 text-sm bg-white border border-[#E2E8F0] rounded-lg text-[#0F172A] placeholder:text-[#94A3B8] focus:outline-none focus:ring-2 focus:ring-[#0F766E]/25 focus:border-[#0F766E]"
          />
        </div>
      </div>

      {searchQuery.trim().length === 0 && (
        <div className="flex items-center gap-1 p-1 bg-[#EBEEF2] rounded-lg overflow-x-auto">
          {STEP_TABS.map((step) => {
            const count = PROJECT_FILES.filter((f) => f.section === step).length;
            const active = selectedStep === step;
            return (
              <button
                key={step}
                type="button"
                onClick={() => {
                  setSelectedStep(step);
                  const first = PROJECT_FILES.find((f) => f.section === step);
                  if (first) setSelectedPath(first.path);
                }}
                className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 cursor-pointer ${
                  active
                    ? 'bg-white text-[#0F172A] shadow-sm'
                    : 'text-[#475569] hover:text-[#0F172A]'
                }`}
              >
                {step} ({count})
              </button>
            );
          })}
        </div>
      )}

      <div className="grid grid-cols-1 lg:grid-cols-12 border border-[#E2E8F0] rounded-xl bg-white overflow-hidden">
        <div className="lg:col-span-4 border-b lg:border-b-0 lg:border-r border-[#E2E8F0] max-h-[560px] overflow-y-auto divide-y divide-[#F1F5F9]">
          {visibleFiles.length === 0 ? (
            <p className="p-5 text-sm text-[#64748B]">No files matched &ldquo;{searchQuery}&rdquo;.</p>
          ) : (
            visibleFiles.map((file) => {
              const selected = file.path === activeFile.path;
              return (
                <button
                  key={file.path}
                  type="button"
                  onClick={() => setSelectedPath(file.path)}
                  className={`w-full text-left px-4 py-3 transition-colors cursor-pointer ${
                    selected ? 'bg-[#E6F4F2]/70' : 'hover:bg-[#F8FAFC]'
                  }`}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span
                      className={`text-xs font-medium truncate ${
                        selected ? 'text-[#0F766E]' : 'text-[#0F172A]'
                      }`}
                    >
                      {file.name}
                    </span>
                    <span className="text-[11px] font-mono tabular-nums text-[#64748B] shrink-0">
                      {file.lines}L
                    </span>
                  </div>
                  <p className="mt-0.5 text-[11px] font-mono text-[#64748B] truncate">
                    {file.path}
                  </p>
                </button>
              );
            })
          )}
        </div>

        <div className="lg:col-span-8 flex flex-col min-w-0 bg-[#0F172A] text-[#E2E8F0]">
          <div className="flex items-center justify-between gap-4 px-5 py-3 border-b border-[#1E293B]">
            <div className="min-w-0">
              <p className="text-xs font-mono text-white truncate">{activeFile.path}</p>
              <p className="text-[11px] text-[#94A3B8]">
                {activeFile.lang} · {activeFile.lines} lines
              </p>
            </div>
            <button
              type="button"
              onClick={handleCopy}
              className="flex items-center gap-1.5 px-3 py-1.5 rounded-md bg-[#1E293B] hover:bg-[#334155] text-xs font-medium text-white transition-colors whitespace-nowrap shrink-0 cursor-pointer"
            >
              {copied ? (
                <>
                  <Check className="w-3.5 h-3.5 text-[#5EEAD4]" />
                  Copied
                </>
              ) : (
                <>
                  <Copy className="w-3.5 h-3.5" />
                  Copy
                </>
              )}
            </button>
          </div>
          <pre className="p-5 overflow-auto max-h-[504px] text-[12px] leading-relaxed font-mono tabular-nums">
            <code>{activeFile.content}</code>
          </pre>
        </div>
      </div>
    </section>
  );
}
