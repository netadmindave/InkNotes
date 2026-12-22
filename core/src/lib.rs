//! inkcore — the InkNotes engine.
pub mod model;
pub mod freehand;
pub mod ink;
pub mod doc;
pub mod dollarp;
pub mod recognize;
pub mod asciimath;
pub mod mathtext;
pub mod cleanup;
#[cfg(feature = "inkmath")]
pub mod inkmath;
pub mod vault;
pub mod jni;
