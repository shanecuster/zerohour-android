//! Changing items: opening the add/edit form, saving it, the settings the
//! form changes, completing tasks and deleting items.
//!
//! These are `Database` methods because they read or write the database, so
//! Kotlin calls them on a background thread. Each one does what the terminal
//! app does for the same action (see `tui/src/app.rs` in the zerohour repo),
//! using core for the work: `FormInput::from_item` to fill an edit form,
//! `FormInput::validate` to check it, `FormData::apply_to` to copy it onto an
//! item, `Db::insert_item` / `Db::update_item` to store it, and
//! `Db::complete_task` / `Db::delete_item` for the swipes, and
//! `Db::undo_complete` / `Db::undo_delete` for the bottom row's `[ undo ]`.

use std::sync::Arc;

use zerohour_core::calendar::WeekStart as CoreWeekStart;
use zerohour_core::clock::format_time;
use zerohour_core::db::{Db, DbError, UndoOutcome as CoreUndoOutcome, settings_keys};
use zerohour_core::form::FormInput;
use zerohour_core::model::{Item, Kind};

use crate::database::{Database, StoredSettings, parse_now};
use crate::error::FfiError;
use crate::form::{CalendarTarget, FormSession, ItemForm, WeekStart};

/// What happened when the user tapped Save.
///
/// `#[derive(uniffi::Enum)]` on an enum whose variants carry fields becomes a
/// Kotlin `sealed class` with one subclass per variant.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum SaveOutcome {
    /// Something in the form is not right yet. Nothing was saved and the form
    /// stays open; `message` is core's explanation (the same words as the
    /// terminal app's, e.g. "Please enter a title.").
    Invalid {
        /// What to fix.
        message: String,
    },
    /// A new item was added.
    Added {
        /// Its title, for the status line.
        title: String,
    },
    /// An existing item was changed.
    Saved {
        /// Its title, for the status line.
        title: String,
    },
}

/// What happened when the user swiped a row right to complete it.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum CompleteOutcome {
    /// The row is an event. Events count down on their own, so there is
    /// nothing to complete (the terminal app says so too); nothing changed.
    NotATask,
    /// The task is done (or already was).
    Done {
        /// Its title, for the status line.
        title: String,
        /// For a repeating task, when the new instance core created is due,
        /// e.g. "Fri Oct 23" or "Fri Oct 23 2:00 PM" (in the terminal app's
        /// words). `None` for a one-off task.
        next_due: Option<String>,
    },
}

/// What happened when the user tapped `[ undo ]` after a Done or a delete.
///
/// Undo works only while the change is still on this phone (see core's
/// `Db::undo_delete` and `Db::undo_complete`): once it has synced, the next
/// sync would bring the change straight back, so core refuses instead. Only
/// `Undone` changed anything; the other three leave the database as it was.
/// Variants without fields become a plain Kotlin `enum class`.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum UndoOutcome {
    /// Taken back: the task is open again, or the item is back in its list.
    Undone,
    /// The change already reached the sync server (or came from another
    /// device), so it can no longer be taken back.
    AlreadySynced,
    /// The item changed after the Done or delete (for example the next
    /// instance of a repeating task was edited), so there is nothing to undo.
    ChangedSince,
    /// No item has that id. Should not happen from the app, which only
    /// offers undo for an item it just changed.
    NotFound,
}

/// Turns core's answer, or core's "no such item" error, into [`UndoOutcome`].
///
/// `Result<CoreUndoOutcome, DbError>` is matched as a whole: `Ok(...)` holds
/// core's answer, `Err(DbError::NotFound(_))` the unknown id (the `_` ignores
/// the id inside it), and any other error (a database failure) is passed on
/// to Kotlin as an exception through `?`'s conversion into `FfiError`.
fn undo_outcome(result: Result<CoreUndoOutcome, DbError>) -> Result<UndoOutcome, FfiError> {
    match result {
        Ok(CoreUndoOutcome::Undone) => Ok(UndoOutcome::Undone),
        Ok(CoreUndoOutcome::AlreadySynced) => Ok(UndoOutcome::AlreadySynced),
        Ok(CoreUndoOutcome::ChangedSince) => Ok(UndoOutcome::ChangedSince),
        Err(DbError::NotFound(_)) => Ok(UndoOutcome::NotFound),
        Err(error) => Err(error.into()),
    }
}

/// Reads the saved first day of the week (Sunday if nothing is saved).
pub(crate) fn load_week_start(db: &Db) -> Result<CoreWeekStart, FfiError> {
    Ok(CoreWeekStart::parse(
        db.get_setting(settings_keys::WEEK_START)?.as_deref(),
    ))
}

#[uniffi::export]
impl Database {
    /// A blank form for adding a task or an event (a Medium task until the
    /// user picks otherwise; core's defaults).
    pub fn new_form(&self) -> Result<Arc<ItemForm>, FfiError> {
        let db = self.lock()?;
        Ok(Arc::new(ItemForm::new(FormSession {
            input: FormInput::default(),
            time_format: StoredSettings::load(&db)?.time_format,
            week_start: load_week_start(&db)?,
            calendar_month: None,
            calendar_target: CalendarTarget::default(),
        })))
    }

    /// A form filled in from the item with this `id`, for editing. Fails if
    /// there is no such item, or it was deleted (for example by a sync since
    /// the screen was drawn).
    pub fn edit_form(&self, id: String) -> Result<Arc<ItemForm>, FfiError> {
        let db = self.lock()?;
        let time_format = StoredSettings::load(&db)?.time_format;
        // `filter` turns a deleted item into `None`, so both cases share the
        // "not found" error below.
        let item = db
            .get_item(&id)?
            .filter(|item| !item.deleted)
            .ok_or_else(|| FfiError::Database {
                detail: "that item no longer exists".to_string(),
            })?;
        Ok(Arc::new(ItemForm::new(FormSession {
            input: FormInput::from_item(&item, time_format),
            time_format,
            week_start: load_week_start(&db)?,
            calendar_month: None,
            calendar_target: CalendarTarget::default(),
        })))
    }

    /// Checks the form and, if everything is right, adds the new item or
    /// saves the changes to the existing one.
    pub fn save_form(&self, form: Arc<ItemForm>, now: String) -> Result<SaveOutcome, FfiError> {
        let now = parse_now(&now)?;
        // Take a copy of the form's values and let its lock go straight away;
        // the database lock is taken next, and holding one lock while taking
        // another is how deadlocks start.
        let input = form.lock()?.input.clone();
        let data = match input.validate(now.local.date()) {
            Ok(data) => data,
            Err(message) => return Ok(SaveOutcome::Invalid { message }),
        };

        let db = self.lock()?;
        match &data.editing {
            Some(id) => {
                // Load the stored item, overwrite the editable fields, save.
                let mut item = db
                    .get_item(id)?
                    .filter(|item| !item.deleted)
                    .ok_or_else(|| FfiError::Database {
                        detail: "that item no longer exists".to_string(),
                    })?;
                data.apply_to(&mut item);
                db.update_item(&mut item, now.utc)?;
                Ok(SaveOutcome::Saved { title: item.title })
            }
            None => {
                let mut item = Item::new(data.kind, data.title.clone(), now.utc);
                data.apply_to(&mut item);
                db.insert_item(&item)?;
                Ok(SaveOutcome::Added { title: item.title })
            }
        }
    }

    /// Saves the calendar's first day of the week (the setting the terminal
    /// app's `w` key changes), so the next form opens with it too.
    pub fn set_week_start(&self, start: WeekStart) -> Result<(), FfiError> {
        let start: CoreWeekStart = start.into();
        self.lock()?
            .set_setting(settings_keys::WEEK_START, start.as_str())?;
        Ok(())
    }

    /// Completes the task with this `id`, as the terminal app's `space` key
    /// does: core marks it done, logs the completion for the stats, and, if
    /// it repeats, creates the next instance, all in one transaction.
    pub fn complete_task(&self, id: String, now: String) -> Result<CompleteOutcome, FfiError> {
        let now = parse_now(&now)?;
        // `mut`: core's `complete_task` needs `&mut Db` for its transaction.
        let mut db = self.lock()?;
        let time_format = StoredSettings::load(&db)?.time_format;
        let item = db
            .get_item(&id)?
            .filter(|item| !item.deleted)
            .ok_or_else(|| FfiError::Database {
                detail: "that item no longer exists".to_string(),
            })?;
        if item.kind == Kind::Event {
            return Ok(CompleteOutcome::NotATask);
        }
        let next = db.complete_task(&id, now.local, now.utc)?;
        // "Fri Oct 23", plus " 2:00 PM" when the next one has a due time.
        let next_due = next.map(|next| {
            let mut due = next
                .date
                .map(|d| d.format("%a %b %d").to_string())
                .unwrap_or_default();
            if let Some(time) = next.due_time {
                due.push(' ');
                due.push_str(&format_time(time, time_format));
            }
            due
        });
        Ok(CompleteOutcome::Done {
            title: item.title,
            next_due,
        })
    }

    /// Deletes the item with this `id` (after the user confirmed). Core only
    /// marks it deleted and keeps the row, so a later sync can pass the
    /// deletion on to other devices.
    pub fn delete_item(&self, id: String, now: String) -> Result<(), FfiError> {
        let now = parse_now(&now)?;
        self.lock()?.delete_item(&id, now.utc)?;
        Ok(())
    }

    /// Takes back the delete of the item with this `id`, as the terminal
    /// app's `u` key does: the item comes back as a newer edit, which a later
    /// sync passes on like any other. Refused once the delete has synced.
    pub fn undo_delete(&self, id: String, now: String) -> Result<UndoOutcome, FfiError> {
        let now = parse_now(&now)?;
        undo_outcome(self.lock()?.undo_delete(&id, now.utc))
    }

    /// Takes back the Done of the task with this `id`, as the terminal app's
    /// `u` key does: the task is open again, its entry in the stats log is
    /// removed, and so is the next instance a repeating task got (if it was
    /// not touched since), all in one transaction. Refused once any of that
    /// has synced.
    pub fn undo_complete(&self, id: String, now: String) -> Result<UndoOutcome, FfiError> {
        let now = parse_now(&now)?;
        // `mut`: core's `undo_complete` needs `&mut Db` for its transaction.
        let mut db = self.lock()?;
        undo_outcome(db.undo_complete(&id, now.utc))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::form::{FormField, ItemKind};

    /// Thu Oct 22 2026, 09:15, two hours ahead of UTC.
    const NOW: &str = "2026-10-22T09:15:00+02:00";

    /// An empty in-memory database, wrapped as Kotlin would get it. It has no
    /// file (`None`), so like the demo it could never sync; these tests never
    /// try to.
    fn empty() -> Arc<Database> {
        Database::wrap(Db::open_in_memory().unwrap(), None)
    }

    #[test]
    fn adding_a_task_validates_then_saves() {
        let db = empty();
        let form = db.new_form().unwrap();
        // Core's own message for an empty title, and nothing saved.
        assert_eq!(
            db.save_form(form.clone(), NOW.into()).unwrap(),
            SaveOutcome::Invalid {
                message: "Please enter a title.".into()
            }
        );
        form.set_text(FormField::Title, "  Renew passport ".into())
            .unwrap();
        form.set_text(FormField::Date, "+3d".into()).unwrap();
        assert_eq!(
            db.save_form(form, NOW.into()).unwrap(),
            SaveOutcome::Added {
                title: "Renew passport".into()
            }
        );
        let items = db.lock().unwrap().list_items().unwrap();
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].date.unwrap().to_string(), "2026-10-25");
        // Stored in UTC: 09:15 at +02:00 is 07:15 UTC.
        assert_eq!(
            items[0].created_at.to_rfc3339(),
            "2026-10-22T07:15:00+00:00"
        );
    }

    #[test]
    fn an_event_needs_a_date() {
        let db = empty();
        let form = db.new_form().unwrap();
        form.set_kind(ItemKind::Event).unwrap();
        form.set_text(FormField::Title, "Lake trip".into()).unwrap();
        assert_eq!(
            db.save_form(form, NOW.into()).unwrap(),
            SaveOutcome::Invalid {
                message: "Events need a date to count down to.".into()
            }
        );
    }

    /// The one stored item's location.
    fn stored_location(db: &Database) -> Option<String> {
        let items = db.lock().unwrap().list_items().unwrap();
        assert_eq!(items.len(), 1);
        items[0].location.clone()
    }

    #[test]
    fn a_location_is_optional_and_saved_on_one_line() {
        for kind in [ItemKind::Task, ItemKind::Event] {
            // What is typed, and what is stored: trimmed, with line breaks
            // and runs of blanks as one blank. Only blanks is no location.
            for (typed, stored) in [
                ("", None),
                ("  \n ", None),
                ("  12 Elm St\r\nSuite   4 ", Some("12 Elm St Suite 4")),
            ] {
                let db = empty();
                let form = db.new_form().unwrap();
                form.set_kind(kind).unwrap();
                form.set_text(FormField::Title, "Dentist".into()).unwrap();
                form.set_text(FormField::Date, "+3d".into()).unwrap();
                form.set_text(FormField::Location, typed.into()).unwrap();
                db.save_form(form, NOW.into()).unwrap();
                assert_eq!(
                    stored_location(&db).as_deref(),
                    stored,
                    "{kind:?} {typed:?}"
                );
            }
        }
    }

    #[test]
    fn a_location_over_200_characters_is_refused_and_never_cut() {
        let db = empty();
        let form = db.new_form().unwrap();
        form.set_text(FormField::Title, "Dentist".into()).unwrap();
        // Accented letters: 200 characters, but 400 bytes.
        let longest = "é".repeat(200);
        form.set_text(FormField::Location, format!("{longest}x"))
            .unwrap();
        assert_eq!(
            db.save_form(form.clone(), NOW.into()).unwrap(),
            SaveOutcome::Invalid {
                message: "The location is too long: 201 characters, and 200 fit.".into()
            }
        );
        // Nothing was saved, and the form still has everything typed.
        assert!(db.lock().unwrap().list_items().unwrap().is_empty());
        let rows = form.view(NOW.into()).unwrap().rows;
        let typed = rows
            .iter()
            .find(|row| row.field == FormField::Location)
            .unwrap();
        assert_eq!(typed.value.chars().count(), 201);

        // Exactly 200 fit.
        form.set_text(FormField::Location, longest.clone()).unwrap();
        db.save_form(form, NOW.into()).unwrap();
        assert_eq!(stored_location(&db), Some(longest));
    }

    #[test]
    fn editing_shows_the_location_and_clearing_it_removes_it() {
        let db = empty();
        let form = db.new_form().unwrap();
        form.set_text(FormField::Title, "Dentist".into()).unwrap();
        form.set_text(FormField::Location, "Elm St office".into())
            .unwrap();
        db.save_form(form, NOW.into()).unwrap();
        let id = db.lock().unwrap().list_items().unwrap()[0].id.clone();

        let form = db.edit_form(id).unwrap();
        let rows = form.view(NOW.into()).unwrap().rows;
        assert!(rows.iter().any(|row| row.value == "Elm St office"));
        form.set_text(FormField::Location, String::new()).unwrap();
        db.save_form(form, NOW.into()).unwrap();
        assert_eq!(stored_location(&db), None);
    }

    #[test]
    fn editing_changes_the_stored_item_and_keeps_its_kind() {
        let db = empty();
        let form = db.new_form().unwrap();
        form.set_kind(ItemKind::Event).unwrap();
        form.set_text(FormField::Title, "Lake trip".into()).unwrap();
        form.set_text(FormField::Date, "2026-11-01".into()).unwrap();
        db.save_form(form, NOW.into()).unwrap();
        let id = db.lock().unwrap().list_items().unwrap()[0].id.clone();

        let edit = db.edit_form(id.clone()).unwrap();
        let view = edit.view(NOW.into()).unwrap();
        assert!(view.editing);
        assert_eq!(view.kind, ItemKind::Event);
        // The kind is fixed when editing.
        edit.set_kind(ItemKind::Task).unwrap();
        edit.set_text(FormField::Title, "Lake weekend".into())
            .unwrap();
        assert_eq!(
            db.save_form(edit, NOW.into()).unwrap(),
            SaveOutcome::Saved {
                title: "Lake weekend".into()
            }
        );
        let item = db.lock().unwrap().get_item(&id).unwrap().unwrap();
        assert_eq!(item.title, "Lake weekend");
        assert_eq!(item.kind, Kind::Event);
        assert!(db.edit_form("no such id".into()).is_err());
    }

    #[test]
    fn week_start_is_saved_and_used_by_the_next_form() {
        let db = empty();
        db.set_week_start(WeekStart::Monday).unwrap();
        let form = db.new_form().unwrap();
        form.open_calendar(NOW.into()).unwrap();
        let cal = form.view(NOW.into()).unwrap().calendar.unwrap();
        assert_eq!(cal.week_start, WeekStart::Monday);
    }

    /// Adds an item through the form and returns its id.
    fn add(db: &Database, kind: ItemKind, title: &str, date: &str, repeat_steps: usize) -> String {
        let form = db.new_form().unwrap();
        form.set_kind(kind).unwrap();
        form.set_text(FormField::Title, title.into()).unwrap();
        form.set_text(FormField::Date, date.into()).unwrap();
        for _ in 0..repeat_steps {
            form.step_choice(FormField::Repeat, true).unwrap();
        }
        db.save_form(form, NOW.into()).unwrap();
        let items = db.lock().unwrap().list_items().unwrap();
        items.into_iter().find(|i| i.title == title).unwrap().id
    }

    #[test]
    fn completing_a_one_off_task() {
        let db = empty();
        let id = add(&db, ItemKind::Task, "Call mum", "today", 0);
        assert_eq!(
            db.complete_task(id.clone(), NOW.into()).unwrap(),
            CompleteOutcome::Done {
                title: "Call mum".into(),
                next_due: None
            }
        );
        let core = db.lock().unwrap();
        assert!(core.get_item(&id).unwrap().unwrap().is_completed());
        assert_eq!(core.list_completions().unwrap().len(), 1);
    }

    #[test]
    fn completing_a_daily_task_makes_the_next_one() {
        let db = empty();
        // One step from "none" is "daily".
        let id = add(&db, ItemKind::Task, "Stretch", "today", 1);
        assert_eq!(
            db.complete_task(id, NOW.into()).unwrap(),
            CompleteOutcome::Done {
                title: "Stretch".into(),
                next_due: Some("Fri Oct 23".into())
            }
        );
    }

    #[test]
    fn an_nth_weekday_task_survives_a_sync_document_and_completes_elsewhere() {
        use zerohour_core::sync::doc::{item_from_doc, item_to_doc};

        // Phone A: Thanksgiving through the form ("nth weekday" is seven
        // steps on from "none"; the full date fills in 4th / Thu / Nov).
        let phone_a = empty();
        let id = add(&phone_a, ItemKind::Task, "Thanksgiving", "2026-11-26", 7);
        let item = phone_a.lock().unwrap().get_item(&id).unwrap().unwrap();
        assert_eq!(item.repeat.to_db_string(), "nth:4:thu:nov");

        // The sync document: version 3 (so builds that only know v2 skip it
        // as newer instead of dropping it), with the rule as stored.
        let doc = item_to_doc(&item, None);
        assert_eq!(doc["v"].as_u64(), Some(3));
        assert_eq!(doc["repeat"].as_str(), Some("nth:4:thu:nov"));
        let decoded = item_from_doc(&doc).unwrap();
        assert_eq!(decoded.repeat, item.repeat);
        assert_eq!(decoded.date, item.date);

        // Phone B: a second database receives the decoded item, and
        // completing it through the FFI makes next year's Thanksgiving.
        let phone_b = empty();
        phone_b.lock().unwrap().insert_item(&decoded).unwrap();
        assert_eq!(
            phone_b.complete_task(id.clone(), NOW.into()).unwrap(),
            CompleteOutcome::Done {
                title: "Thanksgiving".into(),
                next_due: Some("Thu Nov 25".into())
            }
        );
        let open: Vec<_> = phone_b
            .lock()
            .unwrap()
            .list_items()
            .unwrap()
            .into_iter()
            .filter(|i| !i.is_completed())
            .collect();
        assert_eq!(open.len(), 1);
        assert_eq!(open[0].repeat, item.repeat);
        assert_eq!(open[0].date.unwrap().to_string(), "2027-11-25");
    }

    #[test]
    fn events_are_not_completed() {
        let db = empty();
        let id = add(&db, ItemKind::Event, "Lake trip", "2026-11-01", 0);
        assert_eq!(
            db.complete_task(id, NOW.into()).unwrap(),
            CompleteOutcome::NotATask
        );
        assert!(db.lock().unwrap().list_completions().unwrap().is_empty());
    }

    #[test]
    fn deleting_hides_the_item_and_twice_is_an_error() {
        let db = empty();
        let id = add(&db, ItemKind::Task, "Old idea", "", 0);
        db.delete_item(id.clone(), NOW.into()).unwrap();
        assert!(db.lock().unwrap().list_items().unwrap().is_empty());
        assert!(db.delete_item(id.clone(), NOW.into()).is_err());
        assert!(db.complete_task(id, NOW.into()).is_err());
    }

    #[test]
    fn undo_brings_a_deleted_item_back() {
        let db = empty();
        let id = add(&db, ItemKind::Task, "Call mum", "today", 0);
        db.delete_item(id.clone(), NOW.into()).unwrap();
        assert_eq!(
            db.undo_delete(id.clone(), NOW.into()).unwrap(),
            UndoOutcome::Undone
        );
        let items = db.lock().unwrap().list_items().unwrap();
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].title, "Call mum");
        // A second undo finds nothing deleted: nothing changes.
        assert_eq!(
            db.undo_delete(id, NOW.into()).unwrap(),
            UndoOutcome::ChangedSince
        );
    }

    #[test]
    fn undo_reopens_a_daily_task_and_removes_the_next_one() {
        let db = empty();
        let id = add(&db, ItemKind::Task, "Stretch", "today", 1);
        db.complete_task(id.clone(), NOW.into()).unwrap();
        assert_eq!(db.lock().unwrap().list_items().unwrap().len(), 2);
        assert_eq!(
            db.undo_complete(id.clone(), NOW.into()).unwrap(),
            UndoOutcome::Undone
        );
        let core = db.lock().unwrap();
        let items = core.list_items().unwrap();
        // Only the original is left, open again, and the stats log is empty.
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].id, id);
        assert!(!items[0].is_completed());
        assert!(core.list_completions().unwrap().is_empty());
    }

    #[test]
    fn undo_of_an_unknown_or_untouched_item() {
        let db = empty();
        assert_eq!(
            db.undo_delete("no such id".into(), NOW.into()).unwrap(),
            UndoOutcome::NotFound
        );
        assert_eq!(
            db.undo_complete("no such id".into(), NOW.into()).unwrap(),
            UndoOutcome::NotFound
        );
        // An open task has no Done to take back.
        let id = add(&db, ItemKind::Task, "Call mum", "today", 0);
        assert_eq!(
            db.undo_complete(id, NOW.into()).unwrap(),
            UndoOutcome::ChangedSince
        );
    }

    // The refusal once a change has synced (`UndoOutcome::AlreadySynced`)
    // is tested in core (`db.rs` and `sync/engine.rs`), against its fake
    // server; this crate only passes core's answer through `undo_outcome`.
}
