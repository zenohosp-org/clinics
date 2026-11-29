import { useState, useEffect, useLayoutEffect, useRef, useCallback } from "react";
import { createPortal } from "react-dom";
import { ChevronDown, Search, X } from "lucide-react";

/**
 * Generic searchable dropdown — replaces every <select> in the app.
 *
 * Props:
 *   options   — [{ value, label }]
 *   value     — currently selected value (string/number)
 *   onChange  — (value) => void   ← receives the raw value, NOT an event
 *   placeholder — trigger text when nothing is selected
 *   disabled / loading — passed through
 *   className — extra classes on the trigger (unused in hms-* version)
 *
 * Behaviour:
 *   • Shows all options before any typing.
 *   • Filters the full list as the user types.
 *   • Closes + resets query on outside click or after selection.
 *   • X clears the current value (calls onChange("")).
 *   • The open list floats above the page (a portal, fixed position) pinned to the field: a dialog's or table's
 *     scroll area can no longer cut it off. It opens upward when there is more room above, follows the field
 *     when the page scrolls, and is drawn on the popover layer, above dialogs.
 */
export default function SearchableSelect({
  options = [],
  value = "",
  onChange,
  placeholder = "Select…",
  disabled = false,
  loading = false,
  clearable = true,
  searchable = true,
  compact = false, // show value code in trigger instead of full label
}) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState("");
  const containerRef = useRef(null);
  const dropdownRef = useRef(null);
  const searchRef = useRef(null);
  const [position, setPosition] = useState(null);

  useEffect(() => {
    const handler = (e) => {
      // The list lives outside the field (portal): a click in it is not an outside click.
      const inField = containerRef.current?.contains(e.target);
      const inList = dropdownRef.current?.contains(e.target);
      if (containerRef.current && !inField && !inList) {
        setOpen(false);
        setQuery("");
      }
    };
    document.addEventListener("mousedown", handler);
    return () => document.removeEventListener("mousedown", handler);
  }, []);

  useEffect(() => {
    if (open) searchRef.current?.focus();
  }, [open]);

  // Below the field, or above it when the list does not fit below and there is more room above.
  const place = useCallback(() => {
    const field = containerRef.current?.getBoundingClientRect();
    const list = dropdownRef.current;
    if (!field || !list) return;
    const margin = 8;
    const gap = 4;
    const height = list.offsetHeight;
    const width = Math.max(field.width, 180);
    const below = window.innerHeight - field.bottom - margin;
    const above = field.top - margin;
    const top = height > below && above > below
      ? Math.max(margin, field.top - gap - height)
      : field.bottom + gap;
    const left = Math.min(Math.max(margin, field.left), window.innerWidth - width - margin);
    setPosition({ top, left, width });
  }, []);

  const lower = query.toLowerCase();
  const filtered = query
    ? options.filter((o) => o.label.toLowerCase().includes(lower))
    : options;

  const selected = options.find((o) => String(o.value) === String(value));

  useLayoutEffect(() => {
    if (open) place();
    else setPosition(null);
  }, [open, place, filtered.length]);

  useEffect(() => {
    if (!open) return undefined;
    const onScroll = (e) => {
      if (dropdownRef.current?.contains(e.target)) return; // scrolling the list itself
      place();
    };
    window.addEventListener("scroll", onScroll, true);
    window.addEventListener("resize", place);
    return () => {
      window.removeEventListener("scroll", onScroll, true);
      window.removeEventListener("resize", place);
    };
  }, [open, place]);

  const pick = (opt) => {
    onChange(opt.value);
    setOpen(false);
    setQuery("");
  };

  const clear = (e) => {
    e.stopPropagation();
    onChange("");
    setQuery("");
  };

  return (
    <div ref={containerRef} className="hms-searchable-select">
      <button
        type="button"
        disabled={disabled || loading}
        onClick={() => setOpen((o) => !o)}
        className="hms-select__trigger"
      >
        <span className={`hms-select__value ${selected ? "" : "is-placeholder"}`}>
          {loading ? "Loading…" : (compact && selected ? selected.value : (selected?.label ?? placeholder))}
        </span>
        <span className="hms-select__icons">
          {clearable && value && !disabled && (
            <span
              role="button"
              className="hms-select__clear inline-flex items-center justify-center cursor-pointer"
              onClick={clear}
              onKeyDown={(e) => {
                if (e.key === "Enter" || e.key === " ") clear(e);
              }}
              tabIndex={0}
            >
              <X className="w-3 h-3" />
            </span>
          )}
          <ChevronDown className={`hms-select__chevron w-4 h-4 ${open ? "is-open" : ""}`} />
        </span>
      </button>

      {open && createPortal(
        <div
          ref={dropdownRef}
          className="hms-select__dropdown is-floating"
          // Measured hidden first, then placed: it never flashes at the wrong spot.
          style={position
            ? { top: position.top, left: position.left, width: position.width }
            : { top: 0, left: 0, visibility: "hidden" }}
        >
          {searchable && (
            <div className="hms-select__search-row">
              <Search className="w-3 h-3 shrink-0" />
              <input
                ref={searchRef}
                type="text"
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Search…"
                className="hms-select__search-input"
              />
            </div>
          )}
          <ul className="hms-select__list">
            {filtered.length === 0 && (
              <li className="hms-select__empty">No results</li>
            )}
            {Object.entries(
                filtered.reduce((acc, opt) => {
                    const group = opt.group || "";
                    if (!acc[group]) acc[group] = [];
                    acc[group].push(opt);
                    return acc;
                }, {})
            ).map(([groupName, opts]) => (
              <div key={groupName || "ungrouped"}>
                {groupName && (
                  <div className="px-3 py-1.5 text-[10px] font-bold tracking-wider text-gray-500 uppercase bg-gray-50 border-y border-gray-100">
                    {groupName}
                  </div>
                )}
                {opts.map((opt) => (
                  <li
                    key={opt.value}
                    onClick={() => pick(opt)}
                    className={`hms-select__option ${String(value) === String(opt.value) ? "is-selected" : ""}`}
                  >
                    {opt.label}
                  </li>
                ))}
              </div>
            ))}
          </ul>
        </div>,
        document.body,
      )}
    </div>
  );
}
