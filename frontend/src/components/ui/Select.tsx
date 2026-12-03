"use client";

import {
  Children,
  forwardRef,
  isValidElement,
  useEffect,
  useId,
  useLayoutEffect,
  useRef,
  useState,
  type ComponentProps,
  type KeyboardEvent,
  type ReactElement,
  type ReactNode,
} from "react";
import { createPortal } from "react-dom";
import { Check, ChevronDown } from "lucide-react";
import { cn } from "@/lib/cn";

interface Option {
  value: string;
  label: ReactNode;
  disabled: boolean;
}

/** Plain text of an option's children, for the phone panel's title fallback and type-ahead. */
function textOf(node: ReactNode): string {
  if (typeof node === "string" || typeof node === "number") return String(node);
  if (Array.isArray(node)) return node.map(textOf).join("");
  if (isValidElement<{ children?: ReactNode }>(node)) return textOf(node.props.children);
  return "";
}

function readOptions(children: ReactNode): Option[] {
  return Children.toArray(children)
    .filter((c): c is ReactElement<ComponentProps<"option">> => isValidElement(c) && c.type === "option")
    .map((o) => ({
      value: o.props.value === undefined ? textOf(o.props.children) : String(o.props.value),
      label: o.props.children,
      disabled: Boolean(o.props.disabled),
    }));
}

/** Sets a select's value the way a person would, so React and react-hook-form both see the change. */
function setNativeValue(el: HTMLSelectElement, value: string) {
  Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, "value")?.set?.call(el, value);
  el.dispatchEvent(new Event("change", { bubbles: true }));
}

/**
 * The app's dropdown, styled like the date picker: a list under the field from md up, a panel that slides up
 * from the bottom on phones. It takes the same props and <option> children as a native <select>, and keeps a
 * hidden native select underneath, so forms (react-hook-form's register, value/onChange) work unchanged.
 * The visible button carries the id, so a <label htmlFor> names it.
 */
export const Select = forwardRef<HTMLSelectElement, ComponentProps<"select"> & { invalid?: boolean }>(function Select(
  { invalid, className, children, id, disabled, "aria-label": ariaLabel, ...rest },
  ref,
) {
  const native = useRef<HTMLSelectElement | null>(null);
  const button = useRef<HTMLButtonElement>(null);
  const panel = useRef<HTMLDivElement>(null);
  const listId = useId();
  const options = readOptions(children);
  const [current, setCurrent] = useState("");
  const [open, setOpen] = useState(false);
  const [asSheet, setAsSheet] = useState(false);
  const [upward, setUpward] = useState(false);
  const [active, setActive] = useState(0);
  const [title, setTitle] = useState("");

  // The native select is the source of truth: react-hook-form's reset() and controlled values change it without
  // any event, so mirror it after every render. It only sets state when the value differs, so it can't loop.
  // eslint-disable-next-line react-hooks/exhaustive-deps
  useLayoutEffect(() => {
    const v = native.current?.value ?? "";
    if (v !== current) setCurrent(v);
  });

  useEffect(() => {
    if (!open) return;
    function onPointer(e: PointerEvent) {
      const target = e.target as Node;
      if (!button.current?.contains(target) && !panel.current?.contains(target)) setOpen(false);
    }
    document.addEventListener("pointerdown", onPointer);
    return () => document.removeEventListener("pointerdown", onPointer);
  }, [open]);

  // Keep the highlighted option in view while moving with the arrow keys.
  useEffect(() => {
    if (open) panel.current?.querySelector(`[data-index="${active}"]`)?.scrollIntoView({ block: "nearest" });
  }, [open, active]);

  function openList() {
    if (disabled) return;
    const phone = window.matchMedia("(max-width: 767px)").matches;
    setAsSheet(phone);
    const rect = button.current?.getBoundingClientRect();
    setUpward(!phone && rect !== undefined && window.innerHeight - rect.bottom < 300 && rect.top > 300);
    setTitle(ariaLabel ?? (id ? document.querySelector(`label[for="${id}"]`)?.textContent ?? "" : ""));
    const index = options.findIndex((o) => o.value === current);
    setActive(index >= 0 ? index : options.findIndex((o) => !o.disabled));
    setOpen(true);
    requestAnimationFrame(() => panel.current?.querySelector<HTMLElement>("[role=listbox]")?.focus());
  }

  function close() {
    setOpen(false);
    button.current?.focus();
  }

  function choose(option: Option) {
    if (option.disabled || !native.current) return;
    setNativeValue(native.current, option.value);
    setCurrent(option.value);
    close();
  }

  function move(from: number, step: number) {
    for (let i = from + step; i >= 0 && i < options.length; i += step) {
      if (!options[i].disabled) return setActive(i);
    }
  }

  function onListKey(e: KeyboardEvent) {
    if (e.key === "ArrowDown") move(active, 1);
    else if (e.key === "ArrowUp") move(active, -1);
    else if (e.key === "Home") move(-1, 1);
    else if (e.key === "End") move(options.length, -1);
    else if (e.key === "Enter" || e.key === " ") {
      if (options[active]) choose(options[active]);
    } else if (e.key === "Escape") {
      // Close just the list: the surrounding sheet also listens for Esc and would close the whole form.
      e.stopPropagation();
      e.preventDefault();
      return close();
    } else if (e.key === "Tab") return close();
    else if (e.key.length === 1) {
      // Type-ahead: jump to the next option starting with that letter.
      const letter = e.key.toLowerCase();
      const n = options.length;
      for (let k = 1; k <= n; k++) {
        const i = (active + k) % n;
        if (!options[i].disabled && textOf(options[i].label).trim().toLowerCase().startsWith(letter)) return setActive(i);
      }
      return;
    } else return;
    e.preventDefault();
  }

  const selected = options.find((o) => o.value === current);
  const list = (
    <div
      role="listbox"
      id={listId}
      tabIndex={-1}
      aria-label={title || undefined}
      aria-activedescendant={open && options[active] ? `${listId}-${active}` : undefined}
      onKeyDown={onListKey}
      className="max-h-72 overflow-y-auto overscroll-contain py-1 outline-none max-md:max-h-[60dvh]"
    >
      {options.map((o, i) => {
        const isSelected = o.value === current;
        return (
          <div
            key={`${o.value}-${i}`}
            id={`${listId}-${i}`}
            data-index={i}
            role="option"
            aria-selected={isSelected}
            aria-disabled={o.disabled || undefined}
            onPointerEnter={() => !o.disabled && setActive(i)}
            onClick={() => choose(o)}
            className={cn(
              "mx-1 flex min-h-11 cursor-pointer items-center justify-between gap-3 rounded-lg px-3 py-2 text-[15px] ios:text-base",
              o.disabled ? "cursor-not-allowed text-ink/30" : i === active ? "bg-primary-50 text-ink" : "text-ink",
              isSelected && "font-semibold text-primary",
            )}
          >
            <span className="min-w-0">{o.label}</span>
            {isSelected && <Check className="h-4 w-4 shrink-0 text-primary" aria-hidden />}
          </div>
        );
      })}
    </div>
  );

  return (
    <div className="relative">
      {/* Remounted when the options change: a form library sets its saved value when the select mounts, and
          options that load late (courts, batches, plans) would otherwise leave that value unmatched and blank. */}
      <select
        key={options.map((o) => o.value).join("|")}
        ref={(el) => {
          native.current = el;
          if (typeof ref === "function") ref(el);
          else if (ref) ref.current = el;
        }}
        tabIndex={-1}
        aria-hidden
        disabled={disabled}
        className="sr-only"
        {...rest}
      >
        {children}
      </select>
      <button
        ref={button}
        id={id}
        type="button"
        role="combobox"
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-controls={open ? listId : undefined}
        aria-label={ariaLabel}
        aria-invalid={invalid || undefined}
        aria-describedby={invalid && id ? `${id}-error` : undefined}
        disabled={disabled}
        onClick={() => (open ? close() : openList())}
        onKeyDown={(e) => {
          if (["ArrowDown", "ArrowUp", "Enter", " "].includes(e.key)) {
            e.preventDefault();
            openList();
          }
        }}
        className={cn(
          "flex h-12 w-full items-center justify-between gap-2 rounded-xl border bg-white pl-3.5 pr-3 text-left text-[15px] ios:text-base",
          "focus:outline-none focus:ring-2 focus:ring-primary/30 disabled:cursor-not-allowed disabled:bg-surface disabled:text-ink/60",
          invalid ? "border-alert" : open ? "border-primary ring-2 ring-primary/30" : "border-line",
          className,
        )}
      >
        <span className={cn("min-w-0 flex-1 truncate", (!selected || selected.value === "") && "text-muted")}>
          {selected ? selected.label : ""}
        </span>
        <ChevronDown className={cn("h-4 w-4 shrink-0 text-muted transition-transform", open && "rotate-180")} aria-hidden />
      </button>

      {open && !asSheet && (
        <div
          ref={panel}
          className={cn(
            "absolute inset-x-0 z-40 min-w-[12rem] animate-fade-in rounded-xl border border-line bg-white shadow-sheet",
            upward ? "bottom-full mb-2" : "top-full mt-2",
          )}
        >
          {list}
        </div>
      )}
      {open &&
        asSheet &&
        createPortal(
          <div className="fixed inset-0 z-[70]">
            <div className="absolute inset-0 animate-fade-in bg-ink/30" aria-hidden />
            <div ref={panel} className="absolute inset-x-0 bottom-0 animate-slide-in-up rounded-t-2xl bg-white px-2 pb-safe pt-2 shadow-sheet">
              <div className="mx-auto mb-2 h-1.5 w-12 rounded-full bg-line" aria-hidden />
              {title && <p className="mb-1 px-3 text-xs font-semibold uppercase tracking-[0.08em] text-muted">{title}</p>}
              <div className="pb-3">{list}</div>
            </div>
          </div>,
          document.body,
        )}
    </div>
  );
});
