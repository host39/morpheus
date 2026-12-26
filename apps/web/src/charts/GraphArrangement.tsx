export const graphNames = {
  stages: "Sleep Stages",
  movement: "Movement",
  heart: "Heart Rate",
  light: "Light",
  noise: "Noise",
  milestones: "Night Milestones",
  events: "Events",
} as const;

type Graph = keyof typeof graphNames;
export type GraphOption = { id: Graph; visible: boolean };
const graphIds = Object.keys(graphNames) as Graph[];
const storageKey = "morpheus.night-graphs";

export function readGraphArrangement(): GraphOption[] {
  const defaults = graphIds.map((id) => ({ id, visible: true }));
  try {
    const stored: unknown = JSON.parse(localStorage.getItem(storageKey) ?? "null");
    if (!Array.isArray(stored)) return defaults;
    const remaining = new Map(defaults.map((option) => [option.id, option]));
    const saved: GraphOption[] = [];
    for (const option of stored) {
      if (!option || typeof option.visible !== "boolean" || !remaining.delete(option.id)) continue;
      saved.push({ id: option.id, visible: option.visible });
    }
    return [...saved, ...remaining.values()];
  } catch {
    return defaults;
  }
}

export function saveGraphArrangement(options: GraphOption[]) {
  try {
    localStorage.setItem(storageKey, JSON.stringify(options));
  } catch {
    // Arrangement still works for the open page if browser storage is unavailable.
  }
}

export function GraphArrangement({
  options,
  onChange,
}: {
  options: GraphOption[];
  onChange: (options: GraphOption[]) => void;
}) {
  const move = (from: number, to: number) => {
    const item = options[from];
    const other = options[to];
    if (!item || !other) return;
    const arranged = options.slice();
    arranged[from] = other;
    arranged[to] = item;
    onChange(arranged);
  };

  return (
    <details className="graph-arrangement">
      <summary>Arrange Graphs</summary>
      <ul>
        {options.map(({ id, visible }, index) => {
          const name = graphNames[id];
          return (
            <li key={id}>
              <label>
                <input
                  type="checkbox"
                  checked={visible}
                  onChange={(event) => {
                    const checked = event.currentTarget.checked;
                    onChange(
                      options.map((option) =>
                        option.id === id ? { id, visible: checked } : option,
                      ),
                    );
                  }}
                />{" "}
                {name}
              </label>
              <div className="actions">
                <button
                  type="button"
                  aria-label={`Move ${name} Up`}
                  aria-disabled={index === 0}
                  onClick={() => move(index, index - 1)}
                >
                  Up
                </button>
                <button
                  type="button"
                  aria-label={`Move ${name} Down`}
                  aria-disabled={index === options.length - 1}
                  onClick={() => move(index, index + 1)}
                >
                  Down
                </button>
              </div>
            </li>
          );
        })}
      </ul>
    </details>
  );
}
