//! Core backend traits, SSH transport, system/Docker parsers, ring buffer, and Demo-Pi simulator.

pub mod backend;
pub mod backends;
pub mod discovery;
pub mod export;
pub mod parsers;
pub mod ring_buffer;

pub use backend::{HostBackend, TerminalInput, TerminalSessionHandle};
pub use pidesk_domain as domain;
pub use ring_buffer::RollingMetricsBuffer;
