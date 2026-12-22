import type { ReactNode } from "react";

export interface Row {
  id: string;
  cells: ReactNode[];
}

export function Table(props: { label: string; columns: string[]; rows: Row[] }) {
  return (
    <div className="table">
      <table aria-label={props.label}>
        <thead>
          <tr>
            {props.columns.map((column) => (
              <th key={column} scope="col">
                {column}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {props.rows.map((row) => (
            <tr key={row.id}>
              {row.cells.map((cell, position) => (
                <td key={props.columns[position]}>{cell}</td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
