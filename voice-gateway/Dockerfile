FROM python:3.12-slim
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY gateway.py .
USER 65534:65534
CMD ["sh", "-c", "uvicorn gateway:APP --host 0.0.0.0 --port ${PORT:-8080} --ws-max-size 8192 --no-access-log"]
