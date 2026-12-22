use std::ops::RangeInclusive;

pub(crate) const DAY_MS: i64 = 24 * 60 * 60 * 1000;

/// Until the year 2200. Keeps every sum of times far away from an overflow.
const MOMENTS: RangeInclusive<i64> = 0..=7_258_118_400_000;

/// A record that no version of the app can have written.
#[derive(Debug, Clone, PartialEq, Eq, thiserror::Error)]
#[error("{field} {problem}")]
pub struct Invalid {
    /// Name of the field in JSON.
    pub field: &'static str,
    pub problem: &'static str,
}

pub(crate) fn require(
    holds: bool,
    field: &'static str,
    problem: &'static str,
) -> Result<(), Invalid> {
    if holds {
        Ok(())
    } else {
        Err(Invalid { field, problem })
    }
}

pub(crate) fn check_moment(at_ms: i64, field: &'static str) -> Result<(), Invalid> {
    require(MOMENTS.contains(&at_ms), field, "is not a usable time")
}

pub(crate) fn check_text(text: &str, longest: usize, field: &'static str) -> Result<(), Invalid> {
    // PostgreSQL cannot store the null character.
    require(!text.contains('\0'), field, "has a null character")?;
    require(text.chars().count() <= longest, field, "is too long")
}
