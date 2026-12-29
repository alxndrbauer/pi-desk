use pidesk_agent::{start_agent, AgentConfig};
use std::path::PathBuf;

#[tokio::main]
async fn main() {
    let mut cfg = AgentConfig::default();
    if let Ok(bind) = std::env::var("PIDESK_AGENT_BIND") {
        cfg.bind_addr = bind;
    }
    if let Ok(tok) = std::env::var("PIDESK_AGENT_TOKEN") {
        cfg.bearer_token = tok;
    }
    if let Ok(dir) = std::env::var("PIDESK_AGENT_DATA_DIR") {
        cfg.data_dir = PathBuf::from(dir);
    }

    let mut args = std::env::args().skip(1);
    while let Some(arg) = args.next() {
        match arg.as_str() {
            "--version" | "-V" => {
                println!("pidesk-agent {}", env!("CARGO_PKG_VERSION"));
                return;
            }
            "--bind" => {
                if let Some(v) = args.next() {
                    cfg.bind_addr = v;
                }
            }
            "--token" => {
                if let Some(v) = args.next() {
                    cfg.bearer_token = v;
                }
            }
            "--data-dir" => {
                if let Some(v) = args.next() {
                    cfg.data_dir = PathBuf::from(v);
                }
            }
            "--demo" => {
                cfg.demo_mode = true;
            }
            "--cpu-alert" => {
                if let Some(v) = args.next().and_then(|s| s.parse().ok()) {
                    cfg.cpu_alert_threshold = v;
                }
            }
            "--temp-alert" => {
                if let Some(v) = args.next().and_then(|s| s.parse().ok()) {
                    cfg.temp_alert_threshold = v;
                }
            }
            _ => {}
        }
    }

    if cfg.bearer_token.trim().is_empty() {
        eprintln!("Error: PIDESK_AGENT_TOKEN or --token <TOKEN> is required.");
        std::process::exit(2);
    }

    let addr = match start_agent(cfg).await {
        Ok(a) => a,
        Err(e) => {
            eprintln!("Failed to start pidesk-agent: {e}");
            std::process::exit(1);
        }
    };
    println!("pidesk-agent listening on http://{addr}");
    let _ = tokio::signal::ctrl_c().await;
}
