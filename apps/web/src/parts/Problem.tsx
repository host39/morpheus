/** Says what went wrong, without the nights that could not be loaded. */
export function Problem({ error }: { error: Error }) {
  return (
    <p className="problem" role="alert">
      {error.message}
    </p>
  );
}
