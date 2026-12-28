use pidesk_domain::SystemMetrics;
use std::collections::VecDeque;

/// Default capacity for 5 minutes of history at 2-second polling intervals.
pub const DEFAULT_METRICS_CAPACITY: usize = 150;

/// Fixed-capacity in-memory ring buffer storing recent [`SystemMetrics`] samples.
#[derive(Debug, Clone)]
pub struct RollingMetricsBuffer {
    capacity: usize,
    samples: VecDeque<SystemMetrics>,
}

impl Default for RollingMetricsBuffer {
    fn default() -> Self {
        Self::new(DEFAULT_METRICS_CAPACITY)
    }
}

impl RollingMetricsBuffer {
    pub fn new(capacity: usize) -> Self {
        let cap = capacity.max(1);
        Self {
            capacity: cap,
            samples: VecDeque::with_capacity(cap),
        }
    }

    pub fn push(&mut self, sample: SystemMetrics) {
        if self.samples.len() == self.capacity {
            self.samples.pop_front();
        }
        self.samples.push_back(sample);
    }

    pub fn snapshot(&self) -> Vec<SystemMetrics> {
        self.samples.iter().cloned().collect()
    }

    pub fn len(&self) -> usize {
        self.samples.len()
    }

    pub fn is_empty(&self) -> bool {
        self.samples.is_empty()
    }

    pub fn clear(&mut self) {
        self.samples.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use pidesk_domain::ThrottlingStatus;

    fn dummy_sample(ts: u64, cpu: f32) -> SystemMetrics {
        SystemMetrics {
            timestamp_unix_ms: ts,
            cpu_total_percent: cpu,
            cpu_per_core_percent: vec![cpu],
            load_avg_1m: 0.5,
            load_avg_5m: 0.4,
            load_avg_15m: 0.3,
            ram_used_bytes: 1024,
            ram_total_bytes: 4096,
            swap_used_bytes: 0,
            swap_total_bytes: 0,
            disks: vec![],
            network: vec![],
            soc_temp_celsius: Some(45.0),
            throttling: Some(ThrottlingStatus::default()),
            uptime_seconds: 100,
            hostname: "pi5".into(),
            kernel_version: "6.6".into(),
            os_pretty_name: "Debian".into(),
            architecture: "aarch64".into(),
        }
    }

    #[test]
    fn evicts_oldest_when_full() {
        let mut buf = RollingMetricsBuffer::new(3);
        buf.push(dummy_sample(1, 10.0));
        buf.push(dummy_sample(2, 20.0));
        buf.push(dummy_sample(3, 30.0));
        buf.push(dummy_sample(4, 40.0));

        assert_eq!(buf.len(), 3);
        let snap = buf.snapshot();
        assert_eq!(snap[0].timestamp_unix_ms, 2);
        assert_eq!(snap[2].timestamp_unix_ms, 4);
    }
}
