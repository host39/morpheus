import { type ReactNode, useEffect, useRef } from "react";
import { CloseIcon } from "#web/parts/icons.tsx";

/** A modal window. The browser keeps the focus inside and closes it with Escape. */
export function Dialog(props: { title: string; onClose: () => void; children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => dialog.current?.showModal(), []);
  return (
    <dialog className="dialog" ref={dialog} onClose={props.onClose} aria-label={props.title}>
      <header>
        <h2>{props.title}</h2>
        <button
          type="button"
          className="square"
          aria-label="Close"
          onClick={() => dialog.current?.close()}
        >
          <CloseIcon />
        </button>
      </header>
      {props.children}
    </dialog>
  );
}
