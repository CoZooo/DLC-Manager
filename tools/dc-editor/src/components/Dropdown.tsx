import {
  autoUpdate, flip, FloatingFocusManager, FloatingPortal, offset, shift, size,
  useClick, useDismiss, useFloating, useInteractions, useListNavigation, useRole, useTypeahead
} from "@floating-ui/react";
import { Check, ChevronDown } from "lucide-react";
import { type ReactNode, useRef, useState } from "react";

export function useDropdown(placement: "bottom-start" | "bottom-end") {
  const [open, setOpen] = useState(false);
  const floating = useFloating({
    open,
    onOpenChange: setOpen,
    placement,
    strategy: "fixed",
    whileElementsMounted: autoUpdate,
    middleware: [
      offset(6),
      flip({ padding: 8 }),
      shift({ padding: 8 }),
      size({
        padding: 8,
        apply({ elements, rects, availableHeight }) {
          elements.floating.style.setProperty("--trigger-width", `${rects.reference.width}px`);
          elements.floating.style.setProperty("--menu-height", `${Math.max(0, availableHeight)}px`);
        }
      })
    ]
  });
  const click = useClick(floating.context);
  const dismiss = useDismiss(floating.context, { bubbles: false, ancestorScroll: true });
  return { ...floating, open, setOpen, click, dismiss };
}

interface DropdownProps<T extends string> {
  label: string;
  icon?: ReactNode;
  className?: string;
  value: T;
  options: { value: T; label: string; triggerLabel?: string }[];
  onChange(value: T): void;
}

export function Dropdown<T extends string>(props: DropdownProps<T>) {
  const { open, setOpen, context, refs, elements, floatingStyles, click, dismiss } = useDropdown("bottom-end");
  const items = useRef<Array<HTMLButtonElement | null>>([]);
  const labels = useRef<string[]>([]);
  const [activeIndex, setActiveIndex] = useState<number | null>(null);
  const index = props.options.findIndex((option) => option.value === props.value);
  const selectedIndex = index < 0 ? null : index;
  const selected = props.options[index];
  const role = useRole(context, { role: "select" });
  const navigation = useListNavigation(context, {
    listRef: items, activeIndex, selectedIndex, onNavigate: setActiveIndex, focusItemOnOpen: true, loop: true
  });
  const typeahead = useTypeahead(context, {
    listRef: labels, activeIndex, selectedIndex, enabled: open, onMatch: setActiveIndex
  });
  const { getReferenceProps, getFloatingProps, getItemProps } = useInteractions([
    click, dismiss, role, navigation, typeahead
  ]);

  return (
    <>
      <button
        type="button"
        ref={refs.setReference}
        className={props.className ? `dropdown-trigger ${props.className}` : "dropdown-trigger"}
        aria-label={props.label}
        title={selected?.label ?? props.value}
        disabled={!props.options.length}
        {...getReferenceProps()}
      >
        {props.icon}
        <span>{selected?.triggerLabel ?? selected?.label ?? props.value}</span>
        <ChevronDown size={15} aria-hidden />
      </button>
      {open && (
        <FloatingPortal root={elements.domReference?.closest<HTMLElement>('[aria-modal="true"]') ?? undefined}>
          <FloatingFocusManager context={context} modal={false} initialFocus={-1}>
            <div
              ref={refs.setFloating}
              className="dropdown-menu"
              style={floatingStyles}
              aria-label={props.label}
              {...getFloatingProps()}
            >
              {props.options.map((option, i) => (
                <button
                  key={option.value}
                  ref={(node) => {
                    items.current[i] = node;
                    labels.current[i] = option.label;
                  }}
                  type="button"
                  className="dropdown-option"
                  tabIndex={i === activeIndex ? 0 : -1}
                  {...getItemProps({
                    selected: i === selectedIndex,
                    active: i === activeIndex,
                    onClick: () => {
                      setOpen(false);
                      if (i !== selectedIndex) props.onChange(option.value);
                    }
                  })}
                >
                  <span>{option.label}</span>
                  {i === selectedIndex && <Check size={15} aria-hidden />}
                </button>
              ))}
            </div>
          </FloatingFocusManager>
        </FloatingPortal>
      )}
    </>
  );
}
