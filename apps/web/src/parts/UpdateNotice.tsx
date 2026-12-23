import { type FC, useState } from "react";
import { useOutdated } from "#web/pwa/release.ts";

/** Offers a reload to a page that has been open since before an update. It never reloads by itself. */
export const UpdateNotice: FC = () => {
  const outdated = useOutdated();
  const [dismissed, setDismissed] = useState(false);

  return (
    <div aria-live="polite" className="update-notice">
      {outdated && !dismissed && (
        <div>
          <span>A new version is ready.</span>
          <button type="button" onClick={() => window.location.reload()}>
            Reload
          </button>
          <button type="button" onClick={() => setDismissed(true)}>
            Later
          </button>
        </div>
      )}
    </div>
  );
};
